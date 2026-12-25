// enhance_jni.cpp — Real-ESRGAN super-resolution + RIFE frame interpolation
// on ncnn (Vulkan compute with automatic CPU fallback).
//
// Kotlin side: com.cjy.gallery.data.EnhanceNative
//   System.loadLibrary("galleryenhance")
//   external fun srInit(paramPath: String, binPath: String, useVulkan: Boolean): Long
//   external fun srUpscale(handle: Long, pixels: IntArray, w: Int, h: Int, scale: Int): IntArray?
//   external fun rifeInit(paramPath: String, binPath: String, useVulkan: Boolean): Long
//   external fun rifeInterpolate(handle: Long, p0: IntArray, p1: IntArray, w: Int, h: Int, timestep: Float): IntArray?
//   external fun release(handle: Long)
//   external fun vulkanAvailable(): Boolean
//
// Pixels are Android ARGB ints (0xAARRGGBB). The models consume/produce
// planar RGB float in [0,1]; input alpha is dropped, output alpha is 255.
// Model files must be real filesystem paths (ncnn load_param/load_model use
// fopen), so the Kotlin side extracts assets to app storage first.
// Every failure path returns 0 / null instead of crashing.

#include <jni.h>
#include <android/log.h>

#include <algorithm>
#include <cstdint>
#include <limits>
#include <mutex>
#include <new>
#include <string>
#include <vector>

#include "ncnn/platform.h"

// ncnn 20261020 prebuilt was compiled with a newer NDK whose libc++
// exports std::__ndk1::__hash_memory; NDK r27's libc++ does not.
// Provide a compatible FNV-1a implementation so the static link
// resolves (hash quality only affects unordered_map bucket spread).
namespace std {
inline namespace __ndk1 {
__attribute__((visibility("default"))) size_t __hash_memory(const void* p, size_t n) {
    const unsigned char* bytes = static_cast<const unsigned char*>(p);
    size_t h = 1469598103934665603ull;
    for (size_t i = 0; i < n; ++i) {
        h ^= bytes[i];
        h *= 1099511628211ull;
    }
    return h;
}
}  // namespace __ndk1
}  // namespace std
#include "ncnn/mat.h"
#include "ncnn/net.h"
#if NCNN_VULKAN
#include "ncnn/gpu.h"
#endif

#define LOG_TAG "GalleryEnhance"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

constexpr int kNumThreads = 4;
constexpr int kTileSize = 256;        // SR tile edge, in input pixels
constexpr int kTilePad = 16;          // overlap context kept around each SR tile
constexpr int kRifePadMultiple = 32;  // rife-v4.6 flownet needs dims % 32 == 0

// Real-ESRGAN ncnn blob names.
constexpr const char* kSrInputBlob = "data";
constexpr const char* kSrOutputBlob = "output";
// rife-v4.6 single-flownet blob names.
constexpr const char* kRifeInput0Blob = "in0";
constexpr const char* kRifeInput1Blob = "in1";
constexpr const char* kRifeTimestepBlob = "in2";
constexpr const char* kRifeOutputBlob = "out0";

enum class ModelKind { kSr, kRife };

struct EnhanceHandle {
    ncnn::Net net;
    bool vulkan = false;
    // Serializes inference on this net. ncnn Extractors are per-call, but
    // concurrent Vulkan submissions on one device are not worth the risk;
    // callers wanting parallelism should init separate handles.
    // NOTE: release() must not run concurrently with inference on the
    // same handle (the mutex cannot protect the delete itself).
    std::mutex mutex;
};

// True when a Vulkan compute device is usable. The GPU instance is created
// once and deliberately never destroyed: nets built on it may outlive any
// single JNI call, and the process reclaims it at exit.
bool vulkanUsable() {
#if NCNN_VULKAN
    static std::mutex mutex;
    static int cached = -1;
    std::lock_guard<std::mutex> lock(mutex);
    if (cached < 0) {
        int ok = 0;
        if (ncnn::create_gpu_instance() == 0) {
            const int gpuCount = ncnn::get_gpu_count();
            ok = gpuCount > 0 ? 1 : 0;
            LOGI("vulkan gpu_count=%d", gpuCount);
        } else {
            LOGE("create_gpu_instance failed");
        }
        cached = ok;
    }
    return cached == 1;
#else
    return false;
#endif
}

// Copy a rect of ARGB ints into a planar RGB float Mat (values /255).
// dst must be (rectW, rectH, 3) fp32 with elempack=1; channel() accounts
// for the Mat's cstep padding, rows inside a plane are dst.w apart.
void argbRectToRgbMat(const int32_t* src, int srcStride, int srcX, int srcY, ncnn::Mat& dst) {
    float* rPlane = static_cast<float*>(dst.channel(0).data);
    float* gPlane = static_cast<float*>(dst.channel(1).data);
    float* bPlane = static_cast<float*>(dst.channel(2).data);
    constexpr float kInv255 = 1.0f / 255.0f;
    for (int y = 0; y < dst.h; ++y) {
        const int32_t* row = src + (srcY + y) * srcStride + srcX;
        float* rRow = rPlane + y * dst.w;
        float* gRow = gPlane + y * dst.w;
        float* bRow = bPlane + y * dst.w;
        for (int x = 0; x < dst.w; ++x) {
            const uint32_t p = static_cast<uint32_t>(row[x]);
            rRow[x] = static_cast<float>((p >> 16) & 0xFF) * kInv255;
            gRow[x] = static_cast<float>((p >> 8) & 0xFF) * kInv255;
            bRow[x] = static_cast<float>(p & 0xFF) * kInv255;
        }
    }
}

// Same conversion for a whole frame into a possibly larger Mat, padding the
// right/bottom edges by replicating edge pixels (RIFE dimension padding).
void argbToRgbMatEdgePad(const int32_t* src, int w, int h, ncnn::Mat& dst) {
    float* rPlane = static_cast<float*>(dst.channel(0).data);
    float* gPlane = static_cast<float*>(dst.channel(1).data);
    float* bPlane = static_cast<float*>(dst.channel(2).data);
    constexpr float kInv255 = 1.0f / 255.0f;
    for (int y = 0; y < dst.h; ++y) {
        const int32_t* row = src + std::min(y, h - 1) * w;
        float* rRow = rPlane + y * dst.w;
        float* gRow = gPlane + y * dst.w;
        float* bRow = bPlane + y * dst.w;
        for (int x = 0; x < dst.w; ++x) {
            const uint32_t p = static_cast<uint32_t>(row[std::min(x, w - 1)]);
            rRow[x] = static_cast<float>((p >> 16) & 0xFF) * kInv255;
            gRow[x] = static_cast<float>((p >> 8) & 0xFF) * kInv255;
            bRow[x] = static_cast<float>(p & 0xFF) * kInv255;
        }
    }
}

inline int32_t rgbToArgb(float r, float g, float b) {
    auto quantize = [](float v) -> uint32_t {
        v = v < 0.0f ? 0.0f : (v > 1.0f ? 1.0f : v);
        return static_cast<uint32_t>(v * 255.0f + 0.5f);
    };
    return static_cast<int32_t>(0xFF000000u | (quantize(r) << 16) |
                                (quantize(g) << 8) | quantize(b));
}

// Copy a rect of a planar RGB float Mat into ARGB ints (clamp 0..1).
void rgbMatRectToArgb(const ncnn::Mat& src, int srcX, int srcY,
                      int32_t* dst, int dstStride, int dstX, int dstY,
                      int rectW, int rectH) {
    const float* rPlane = static_cast<const float*>(src.channel(0).data);
    const float* gPlane = static_cast<const float*>(src.channel(1).data);
    const float* bPlane = static_cast<const float*>(src.channel(2).data);
    for (int y = 0; y < rectH; ++y) {
        const float* rRow = rPlane + (srcY + y) * src.w + srcX;
        const float* gRow = gPlane + (srcY + y) * src.w + srcX;
        const float* bRow = bPlane + (srcY + y) * src.w + srcX;
        int32_t* dstRow = dst + (dstY + y) * dstStride + dstX;
        for (int x = 0; x < rectW; ++x) {
            dstRow[x] = rgbToArgb(rRow[x], gRow[x], bRow[x]);
        }
    }
}

// Extractor::extract normally hands back an fp32 / elempack=1 Mat; normalize
// anyway so a packed or fp16 blob is never misread as planar floats.
bool normalizeOutputMat(ncnn::Mat& mat) {
    if (mat.empty()) {
        return false;
    }
    if (mat.elempack != 1) {
        ncnn::Mat unpacked;
        ncnn::convert_packing(mat, unpacked, 1);
        if (unpacked.empty() || unpacked.elempack != 1) {
            LOGE("convert_packing to elempack=1 failed");
            return false;
        }
        mat = unpacked;
    }
    if (mat.elembits() != 32) {
        LOGE("unexpected output elembits=%d", mat.elembits());
        return false;
    }
    return mat.c >= 3 && mat.w > 0 && mat.h > 0;
}

// One tiny inference with the real blob names. Catches a Vulkan device that
// enumerates fine but fails at submit time, and model/blob mismatches,
// while init can still fall back to CPU (or fail cleanly) instead of
// handing back a handle whose every call returns null.
bool smokeTest(EnhanceHandle* handle, ModelKind kind) {
    ncnn::Extractor ex = handle->net.create_extractor();
    ncnn::Mat out;
    if (kind == ModelKind::kSr) {
        ncnn::Mat in(16, 16, 3);
        if (in.empty()) return false;
        in.fill(0.5f);
        if (ex.input(kSrInputBlob, in) != 0) return false;
        if (ex.extract(kSrOutputBlob, out) != 0) return false;
    } else {
        ncnn::Mat in0(kRifePadMultiple, kRifePadMultiple, 3);
        ncnn::Mat in1(kRifePadMultiple, kRifePadMultiple, 3);
        ncnn::Mat timestep(1, 1, 1);
        if (in0.empty() || in1.empty() || timestep.empty()) return false;
        in0.fill(0.5f);
        in1.fill(0.5f);
        timestep.fill(0.5f);
        if (ex.input(kRifeInput0Blob, in0) != 0) return false;
        if (ex.input(kRifeInput1Blob, in1) != 0) return false;
        if (ex.input(kRifeTimestepBlob, timestep) != 0) return false;
        if (ex.extract(kRifeOutputBlob, out) != 0) return false;
    }
    return normalizeOutputMat(out);
}

// Load a net, trying Vulkan first when requested and usable. Any failure on
// the Vulkan attempt (load or smoke inference) reloads from scratch with
// use_vulkan_compute=false; a CPU failure returns nullptr.
EnhanceHandle* loadNet(const char* paramPath, const char* binPath,
                       bool useVulkan, ModelKind kind) {
    const bool tryVulkanFirst = useVulkan && vulkanUsable();
    for (int attempt = 0; attempt < 2; ++attempt) {
        if (attempt == 1 && !tryVulkanFirst) {
            break;  // CPU was already the first (only) attempt
        }
        const bool wantVulkan = tryVulkanFirst && attempt == 0;

        EnhanceHandle* handle = new (std::nothrow) EnhanceHandle();
        if (!handle) {
            return nullptr;
        }

        ncnn::Option& opt = handle->net.opt;
        opt.num_threads = kNumThreads;
        opt.use_vulkan_compute = wantVulkan;
        opt.use_packing_layout = true;
        opt.use_fp16_packed = true;
        opt.use_fp16_storage = true;
        // fp16 arithmetic on GPU only: on CPU it costs precision and, on
        // cores without fp16 NEON, speed. fp16 storage stays on either way.
        opt.use_fp16_arithmetic = wantVulkan;

#if NCNN_VULKAN
        if (wantVulkan) {
            int gpuIndex = ncnn::get_default_gpu_index();
            if (gpuIndex < 0) {
                gpuIndex = 0;
            }
            handle->net.set_vulkan_device(gpuIndex);
        }
#endif

        bool ok = handle->net.load_param(paramPath) == 0 &&
                  handle->net.load_model(binPath) == 0;
        if (!ok) {
            LOGE("load failed param=%s bin=%s vulkan=%d", paramPath, binPath,
                 wantVulkan ? 1 : 0);
        } else if (!smokeTest(handle, kind)) {
            LOGE("smoke test failed param=%s vulkan=%d", paramPath,
                 wantVulkan ? 1 : 0);
            ok = false;
        }

        if (ok) {
            handle->vulkan = wantVulkan;
            LOGI("loaded %s vulkan=%d", paramPath, wantVulkan ? 1 : 0);
            return handle;
        }
        delete handle;
        if (wantVulkan) {
            LOGE("falling back to CPU for %s", paramPath);
        }
    }
    return nullptr;
}

bool srUpscaleImpl(EnhanceHandle* handle, const int32_t* src, int w, int h,
                   int scale, int32_t* dst) {
    const int outW = w * scale;
    std::lock_guard<std::mutex> lock(handle->mutex);
    for (int ty = 0; ty < h; ty += kTileSize) {
        const int tileH = std::min(kTileSize, h - ty);
        for (int tx = 0; tx < w; tx += kTileSize) {
            const int tileW = std::min(kTileSize, w - tx);
            // Context window: the tile plus overlap pad on every side,
            // clamped to the image. The pad gives the convolutions real
            // neighbours at tile borders so seams do not show; only the
            // tile core is pasted into the output.
            const int inX0 = std::max(0, tx - kTilePad);
            const int inY0 = std::max(0, ty - kTilePad);
            const int inX1 = std::min(w, tx + tileW + kTilePad);
            const int inY1 = std::min(h, ty + tileH + kTilePad);

            ncnn::Mat in(inX1 - inX0, inY1 - inY0, 3);
            if (in.empty()) {
                LOGE("sr tile Mat alloc failed %dx%d", inX1 - inX0, inY1 - inY0);
                return false;
            }
            argbRectToRgbMat(src, w, inX0, inY0, in);

            ncnn::Extractor ex = handle->net.create_extractor();
            if (ex.input(kSrInputBlob, in) != 0) {
                LOGE("sr input blob '%s' rejected", kSrInputBlob);
                return false;
            }
            ncnn::Mat out;
            if (ex.extract(kSrOutputBlob, out) != 0 || !normalizeOutputMat(out)) {
                LOGE("sr extract failed at tile (%d,%d)", tx, ty);
                return false;
            }
            // The scale is fixed by the model weights; verify it matches the
            // requested scale instead of stitching a wrong-sized output.
            if (out.w != in.w * scale || out.h != in.h * scale) {
                LOGE("sr output %dx%d != expected %dx%d (scale=%d)", out.w, out.h,
                     in.w * scale, in.h * scale, scale);
                return false;
            }
            rgbMatRectToArgb(out, (tx - inX0) * scale, (ty - inY0) * scale,
                             dst, outW, tx * scale, ty * scale,
                             tileW * scale, tileH * scale);
        }
    }
    return true;
}

bool rifeInterpolateImpl(EnhanceHandle* handle, const int32_t* p0,
                         const int32_t* p1, int w, int h, float timestep,
                         int32_t* dst) {
    const int padW = (w + kRifePadMultiple - 1) / kRifePadMultiple * kRifePadMultiple;
    const int padH = (h + kRifePadMultiple - 1) / kRifePadMultiple * kRifePadMultiple;

    ncnn::Mat in0(padW, padH, 3);
    ncnn::Mat in1(padW, padH, 3);
    ncnn::Mat ts(1, 1, 1);
    if (in0.empty() || in1.empty() || ts.empty()) {
        LOGE("rife Mat alloc failed %dx%d", padW, padH);
        return false;
    }
    argbToRgbMatEdgePad(p0, w, h, in0);
    argbToRgbMatEdgePad(p1, w, h, in1);
    ts.fill(std::min(1.0f, std::max(0.0f, timestep)));

    ncnn::Mat out;
    {
        std::lock_guard<std::mutex> lock(handle->mutex);
        ncnn::Extractor ex = handle->net.create_extractor();
        if (ex.input(kRifeInput0Blob, in0) != 0 ||
            ex.input(kRifeInput1Blob, in1) != 0 ||
            ex.input(kRifeTimestepBlob, ts) != 0) {
            LOGE("rife input blob rejected");
            return false;
        }
        if (ex.extract(kRifeOutputBlob, out) != 0 || !normalizeOutputMat(out)) {
            LOGE("rife extract failed");
            return false;
        }
    }
    // Output is the padded size (or already cropped by the model); either
    // way the wanted frame is the top-left w x h.
    if (out.w < w || out.h < h) {
        LOGE("rife output %dx%d smaller than frame %dx%d", out.w, out.h, w, h);
        return false;
    }
    rgbMatRectToArgb(out, 0, 0, dst, w, 0, 0, w, h);
    return true;
}

std::string jstringToStd(JNIEnv* env, jstring s) {
    if (!s) {
        return std::string();
    }
    const char* chars = env->GetStringUTFChars(s, nullptr);
    if (!chars) {
        return std::string();
    }
    std::string out(chars);
    env->ReleaseStringUTFChars(s, chars);
    return out;
}

jlong initImpl(JNIEnv* env, jstring paramPath, jstring binPath,
               jboolean useVulkan, ModelKind kind) {
    const std::string param = jstringToStd(env, paramPath);
    const std::string bin = jstringToStd(env, binPath);
    if (param.empty() || bin.empty()) {
        LOGE("init with empty param/bin path");
        return 0;
    }
    EnhanceHandle* handle =
        loadNet(param.c_str(), bin.c_str(), useVulkan == JNI_TRUE, kind);
    return reinterpret_cast<jlong>(handle);
}

// Copy a jintArray of exactly count pixels into a native buffer.
bool readPixels(JNIEnv* env, jintArray pixels, int64_t count,
                std::vector<int32_t>& out) {
    if (!pixels || count <= 0 ||
        count > std::numeric_limits<int32_t>::max()) {
        return false;
    }
    if (env->GetArrayLength(pixels) < count) {
        LOGE("pixel array shorter than w*h");
        return false;
    }
    out.resize(static_cast<size_t>(count));
    env->GetIntArrayRegion(pixels, 0, static_cast<jsize>(count),
                           reinterpret_cast<jint*>(out.data()));
    return !env->ExceptionCheck();
}

jintArray writePixels(JNIEnv* env, const std::vector<int32_t>& pixels) {
    if (pixels.size() >
        static_cast<size_t>(std::numeric_limits<int32_t>::max())) {
        return nullptr;
    }
    jintArray result = env->NewIntArray(static_cast<jsize>(pixels.size()));
    if (!result) {
        return nullptr;
    }
    env->SetIntArrayRegion(result, 0, static_cast<jsize>(pixels.size()),
                           reinterpret_cast<const jint*>(pixels.data()));
    if (env->ExceptionCheck()) {
        return nullptr;
    }
    return result;
}

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_cjy_gallery_data_EnhanceNative_srInit(JNIEnv* env, jobject /*thiz*/,
                                               jstring paramPath, jstring binPath,
                                               jboolean useVulkan) {
    try {
        return initImpl(env, paramPath, binPath, useVulkan, ModelKind::kSr);
    } catch (...) {
        LOGE("srInit exception");
        return 0;
    }
}

JNIEXPORT jintArray JNICALL
Java_com_cjy_gallery_data_EnhanceNative_srUpscale(JNIEnv* env, jobject /*thiz*/,
                                                  jlong handleValue,
                                                  jintArray pixels, jint w,
                                                  jint h, jint scale) {
    try {
        EnhanceHandle* handle = reinterpret_cast<EnhanceHandle*>(handleValue);
        if (!handle || w <= 0 || h <= 0 || scale <= 0) {
            return nullptr;
        }
        const int64_t inCount = static_cast<int64_t>(w) * h;
        const int64_t outCount = inCount * scale * scale;
        if (outCount > std::numeric_limits<int32_t>::max()) {
            LOGE("sr output too large: %dx%d scale=%d", w, h, scale);
            return nullptr;
        }
        std::vector<int32_t> src;
        if (!readPixels(env, pixels, inCount, src)) {
            return nullptr;
        }
        std::vector<int32_t> dst(static_cast<size_t>(outCount));
        if (!srUpscaleImpl(handle, src.data(), w, h, scale, dst.data())) {
            return nullptr;
        }
        return writePixels(env, dst);
    } catch (...) {
        LOGE("srUpscale exception");
        return nullptr;
    }
}

JNIEXPORT jlong JNICALL
Java_com_cjy_gallery_data_EnhanceNative_rifeInit(JNIEnv* env, jobject /*thiz*/,
                                                 jstring paramPath, jstring binPath,
                                                 jboolean useVulkan) {
    try {
        return initImpl(env, paramPath, binPath, useVulkan, ModelKind::kRife);
    } catch (...) {
        LOGE("rifeInit exception");
        return 0;
    }
}

JNIEXPORT jintArray JNICALL
Java_com_cjy_gallery_data_EnhanceNative_rifeInterpolate(
    JNIEnv* env, jobject /*thiz*/, jlong handleValue, jintArray p0,
    jintArray p1, jint w, jint h, jfloat timestep) {
    try {
        EnhanceHandle* handle = reinterpret_cast<EnhanceHandle*>(handleValue);
        if (!handle || w <= 0 || h <= 0) {
            return nullptr;
        }
        const int64_t count = static_cast<int64_t>(w) * h;
        std::vector<int32_t> src0;
        std::vector<int32_t> src1;
        if (!readPixels(env, p0, count, src0) ||
            !readPixels(env, p1, count, src1)) {
            return nullptr;
        }
        std::vector<int32_t> dst(static_cast<size_t>(count));
        if (!rifeInterpolateImpl(handle, src0.data(), src1.data(), w, h,
                                 timestep, dst.data())) {
            return nullptr;
        }
        return writePixels(env, dst);
    } catch (...) {
        LOGE("rifeInterpolate exception");
        return nullptr;
    }
}

JNIEXPORT void JNICALL
Java_com_cjy_gallery_data_EnhanceNative_release(JNIEnv* /*env*/,
                                                jobject /*thiz*/,
                                                jlong handleValue) {
    try {
        delete reinterpret_cast<EnhanceHandle*>(handleValue);
    } catch (...) {
        LOGE("release exception");
    }
}

JNIEXPORT jboolean JNICALL
Java_com_cjy_gallery_data_EnhanceNative_vulkanAvailable(JNIEnv* /*env*/,
                                                        jobject /*thiz*/) {
    try {
        return vulkanUsable() ? JNI_TRUE : JNI_FALSE;
    } catch (...) {
        LOGE("vulkanAvailable exception");
        return JNI_FALSE;
    }
}

}  // extern "C"

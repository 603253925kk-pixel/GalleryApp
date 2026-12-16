#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <mutex>
#include <string>
#include <vector>
#include <sstream>
#include "whisper.h"

#define LOG_TAG "GalleryWhisper"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

static std::string jsonEscape(const std::string &s) {
    std::string out;
    out.reserve(s.size() + 8);
    for (char c : s) {
        switch (c) {
            case '"': out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\n': out += "\\n"; break;
            case '\r': out += "\\r"; break;
            case '\t': out += "\\t"; break;
            default:
                if (static_cast<unsigned char>(c) < 0x20) {
                    char buf[8];
                    snprintf(buf, sizeof(buf), "\\u%04x", c);
                    out += buf;
                } else {
                    out += c;
                }
        }
    }
    return out;
}

// The turbo model is ~574MB mmap'd. Reloading it for every 60s
// slice re-pages the whole model each time; under swap pressure
// the decode threads sit in D state re-reading pages and a slice
// never finishes (build-69 field report: 16 minutes, no progress).
// Keep one context alive across slices; releaseContext() frees it
// when the generation queue drains.
static std::mutex g_ctxMutex;
static whisper_context *g_ctx = nullptr;
static std::string g_ctxModelPath;

static whisper_context *getContext(const std::string &modelPath) {
    if (g_ctx != nullptr && g_ctxModelPath == modelPath) return g_ctx;
    if (g_ctx != nullptr) {
        whisper_free(g_ctx);
        g_ctx = nullptr;
        g_ctxModelPath.clear();
    }
    whisper_context_params cparams = whisper_context_default_params();
    cparams.use_gpu = false;
    cparams.flash_attn = true;
    g_ctx = whisper_init_from_file_with_params(modelPath.c_str(), cparams);
    if (g_ctx != nullptr) g_ctxModelPath = modelPath;
    return g_ctx;
}

extern "C" JNIEXPORT void JNICALL
Java_com_cjy_gallery_subtitle_WhisperJni_releaseContext(
        JNIEnv * /*env*/, jobject /*thiz*/) {
    std::lock_guard<std::mutex> lock(g_ctxMutex);
    if (g_ctx != nullptr) {
        whisper_free(g_ctx);
        g_ctx = nullptr;
        g_ctxModelPath.clear();
    }
}

// Intra-chunk progress bridge: whisper_full invokes this on the
// calling thread during decode; forward the percentage to the
// Kotlin ProgressListener so the UI moves inside a long window.
struct ProgressBridge {
    JNIEnv *env;
    jobject listener; // global ref, may be nullptr
    jmethodID onProgress;
    int lastPct;
};

static void progressCallback(whisper_context * /*ctx*/, whisper_state * /*state*/,
                             int progress, void *user_data) {
    auto *bridge = static_cast<ProgressBridge *>(user_data);
    if (bridge == nullptr || bridge->listener == nullptr) return;
    if (progress == bridge->lastPct) return;
    bridge->lastPct = progress;
    bridge->env->CallVoidMethod(bridge->listener, bridge->onProgress, (jint) progress);
    if (bridge->env->ExceptionCheck()) bridge->env->ExceptionClear();
}

// User cancellation: whisper_full polls this during decode (and
// between encoder chunks). Without it a cancel tap had to wait
// for the whole 60s window to finish — under background
// throttling that read as "cancel does nothing" (build-84 field
// report). requestAbort() flips the flag from any thread;
// transcribe() clears it on entry.
static std::atomic<bool> g_abort{false};

static bool abortCallback(void * /*user_data*/) {
    return g_abort.load(std::memory_order_relaxed);
}

extern "C" JNIEXPORT void JNICALL
Java_com_cjy_gallery_subtitle_WhisperJni_requestAbort(
        JNIEnv * /*env*/, jobject /*thiz*/) {
    g_abort.store(true, std::memory_order_relaxed);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_cjy_gallery_subtitle_WhisperJni_transcribe(
        JNIEnv *env, jobject /*thiz*/,
        jstring modelPath, jfloatArray pcm, jint nThreads, jstring language,
        jobject progressListener) {
    const char *modelPathC = env->GetStringUTFChars(modelPath, nullptr);
    const char *langC = env->GetStringUTFChars(language, nullptr);
    std::string modelPathStr(modelPathC);
    std::string langStr(langC);
    env->ReleaseStringUTFChars(modelPath, modelPathC);
    env->ReleaseStringUTFChars(language, langC);

    jsize n = env->GetArrayLength(pcm);
    std::vector<float> samples(n);
    env->GetFloatArrayRegion(pcm, 0, n, samples.data());

    std::lock_guard<std::mutex> lock(g_ctxMutex);
    whisper_context *ctx = getContext(modelPathStr);
    if (ctx == nullptr) {
        LOGE("failed to init whisper context");
        return env->NewStringUTF("[]");
    }

    whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.print_progress = false;
    params.print_realtime = false;
    params.print_timestamps = false;
    params.print_special = false;
    params.translate = false;
    params.language = langStr.c_str();
    params.detect_language = (langStr == "auto");
    params.n_threads = nThreads;
    // Slices are independent 60s chunks with manually offset
    // timestamps: carrying prompt context across slices only adds
    // repetition loops on music/noise.
    params.no_context = true;
    params.single_segment = false;
    params.max_len = 0;
    params.token_timestamps = false;
    params.temperature = 0.0f;
    // No temperature fallback: on music/noise the fallback ladder
    // re-decodes the same window up to 6 times, multiplying slice
    // time for no subtitle benefit.
    params.temperature_inc = 0.0f;
    // Hallucination guards for music/noise slices: suppress blank
    // and non-speech tokens, cap tokens per segment so a repetition
    // loop cannot burn the whole slice budget.
    params.suppress_blank = true;
    params.suppress_nst = true;
    params.max_tokens = 256;

    ProgressBridge bridge{env, nullptr, nullptr, -1};
    if (progressListener != nullptr) {
        jclass cls = env->GetObjectClass(progressListener);
        bridge.onProgress = env->GetMethodID(cls, "onProgress", "(I)V");
        if (bridge.onProgress != nullptr) {
            bridge.listener = env->NewGlobalRef(progressListener);
        }
        env->DeleteLocalRef(cls);
    }
    if (bridge.listener != nullptr) {
        params.progress_callback = progressCallback;
        params.progress_callback_user_data = &bridge;
    }
    g_abort.store(false, std::memory_order_relaxed);
    params.abort_callback = abortCallback;
    params.abort_callback_user_data = nullptr;

    int rc = whisper_full(ctx, params, samples.data(), (int) samples.size());
    if (bridge.listener != nullptr) env->DeleteGlobalRef(bridge.listener);
    if (rc != 0) {
        LOGE("whisper_full failed rc=%d", rc);
        return env->NewStringUTF("[]");
    }

    std::ostringstream oss;
    oss << "[";
    int nSeg = whisper_full_n_segments(ctx);
    for (int i = 0; i < nSeg; i++) {
        int64_t t0 = whisper_full_get_segment_t0(ctx, i); // centiseconds
        int64_t t1 = whisper_full_get_segment_t1(ctx, i);
        const char *text = whisper_full_get_segment_text(ctx, i);
        if (i > 0) oss << ",";
        oss << "{\"startMs\":" << (t0 * 10)
            << ",\"endMs\":" << (t1 * 10)
            << ",\"text\":\"" << jsonEscape(text ? text : "") << "\"}";
    }
    oss << "]";
    return env->NewStringUTF(oss.str().c_str());
}

// Detects the spoken language of a PCM chunk once, so the caller can
// lock it for every following slice. Per-slice auto-detection drifts
// on music/noise slices (a Chinese video suddenly "speaking"
// Welsh), producing hallucinated foreign subtitles. Returns the
// whisper language code ("zh", "en", ...) or "" on failure.
extern "C" JNIEXPORT jstring JNICALL
Java_com_cjy_gallery_subtitle_WhisperJni_detectLanguage(
        JNIEnv *env, jobject /*thiz*/,
        jstring modelPath, jfloatArray pcm, jint nThreads) {
    const char *modelPathC = env->GetStringUTFChars(modelPath, nullptr);
    std::string modelPathStr(modelPathC);
    env->ReleaseStringUTFChars(modelPath, modelPathC);

    jsize n = env->GetArrayLength(pcm);
    std::vector<float> samples(n);
    env->GetFloatArrayRegion(pcm, 0, n, samples.data());

    std::lock_guard<std::mutex> lock(g_ctxMutex);
    whisper_context *ctx = getContext(modelPathStr);
    if (ctx == nullptr) return env->NewStringUTF("");
    if (whisper_pcm_to_mel(ctx, samples.data(), (int) samples.size(), nThreads) != 0) {
        return env->NewStringUTF("");
    }
    // lang_probs may be nullptr when only the id is needed.
    int langId = whisper_lang_auto_detect(ctx, 0, nThreads, nullptr);
    if (langId < 0) return env->NewStringUTF("");
    const char *code = whisper_lang_str(langId);
    return env->NewStringUTF(code ? code : "");
}

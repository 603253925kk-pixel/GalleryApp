// Minimal JNI binding to libmpv (LGPLv2.1+) for the fallback playback
// engine. Written for ScrubGallery; talks to libmpv's public C API only
// (mpv/client.h), no mpv-android app code is used.
#include <jni.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <android/log.h>
#include <dlfcn.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include <mpv/client.h>

#define LOG_TAG "MpvJni"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

typedef struct {
    mpv_handle *mpv;
    JavaVM *vm;
    jobject callback; // global ref to MpvEngine
    pthread_t event_thread;
    volatile int running;
    ANativeWindow *window;
} MpvCtx;

static jmethodID mid_on_event = NULL;
static jmethodID mid_on_log = NULL;

// Build-39 audio fix (root cause of "Could not open/initialize audio
// device -> no sound" on every mpv-format file): libmpv's audiotrack
// AO and FFmpeg's mediacodec path obtain the JavaVM through
// av_jni_get_java_vm(), which returns NULL unless the host app called
// av_jni_set_java_vm() first. mpv-android does that inside its own
// libplayer.so JNI_OnLoad — which we deliberately do not ship — so
// our embedding never registered the VM and AO init always failed.
// Register it here, in our own JNI_OnLoad, before any mpv_create().
typedef int (*av_jni_set_java_vm_fn)(void *vm, void *log_ctx);

static void register_java_vm(JavaVM *vm) {
    void *handle = dlopen("libavcodec.so", RTLD_NOW | RTLD_GLOBAL);
    if (!handle) {
        LOGE("dlopen libavcodec.so failed: %s", dlerror());
        return;
    }
    av_jni_set_java_vm_fn set_vm =
        (av_jni_set_java_vm_fn) dlsym(handle, "av_jni_set_java_vm");
    if (!set_vm) {
        LOGE("av_jni_set_java_vm not found: %s", dlerror());
        return;
    }
    int rc = set_vm((void *) vm, NULL);
    if (rc < 0) LOGE("av_jni_set_java_vm failed: %d", rc);
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void) reserved;
    register_java_vm(vm);
    return JNI_VERSION_1_6;
}

// Event codes mirrored in MpvEngine.kt
#define EV_FILE_LOADED 1
#define EV_END_FILE 2
#define EV_SEEK 3
#define EV_PLAYBACK_RESTART 4
#define EV_VIDEO_RECONFIG 5

static void *event_thread_main(void *arg) {
    MpvCtx *ctx = (MpvCtx *) arg;
    JNIEnv *env = NULL;
    if ((*ctx->vm)->AttachCurrentThread(ctx->vm, &env, NULL) != JNI_OK) {
        return NULL;
    }
    while (ctx->running) {
        mpv_event *event = mpv_wait_event(ctx->mpv, 0.5);
        if (!event || event->event_id == MPV_EVENT_NONE) continue;
        if (event->event_id == MPV_EVENT_SHUTDOWN) break;
        if (event->event_id == MPV_EVENT_LOG_MESSAGE) {
            mpv_event_log_message *msg = (mpv_event_log_message *) event->data;
            if (msg && msg->level && strcmp(msg->level, "error") == 0 && mid_on_log) {
                jstring jtext = (*env)->NewStringUTF(env, msg->text ? msg->text : "");
                (*env)->CallVoidMethod(env, ctx->callback, mid_on_log, jtext);
                (*env)->DeleteLocalRef(env, jtext);
            }
            continue;
        }
        int code = 0;
        int arg1 = 0;
        switch (event->event_id) {
            case MPV_EVENT_FILE_LOADED: code = EV_FILE_LOADED; break;
            case MPV_EVENT_END_FILE: {
                code = EV_END_FILE;
                mpv_event_end_file *ef = (mpv_event_end_file *) event->data;
                if (ef) arg1 = ef->reason; // 0=eof 2=stop 3=quit 4=error 5=redirect
                break;
            }
            case MPV_EVENT_SEEK: code = EV_SEEK; break;
            case MPV_EVENT_PLAYBACK_RESTART: code = EV_PLAYBACK_RESTART; break;
            case MPV_EVENT_VIDEO_RECONFIG: code = EV_VIDEO_RECONFIG; break;
            default: break;
        }
        if (code != 0 && mid_on_event) {
            (*env)->CallVoidMethod(env, ctx->callback, mid_on_event, code, arg1);
        }
        if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
    }
    (*ctx->vm)->DetachCurrentThread(ctx->vm);
    return NULL;
}

JNIEXPORT jlong JNICALL
Java_com_cjy_gallery_player_MpvEngine_nativeCreate(JNIEnv *env, jobject thiz) {
    MpvCtx *ctx = (MpvCtx *) calloc(1, sizeof(MpvCtx));
    if (!ctx) return 0;
    (*env)->GetJavaVM(env, &ctx->vm);
    ctx->callback = (*env)->NewGlobalRef(env, thiz);
    ctx->mpv = mpv_create();
    if (!ctx->mpv) {
        LOGE("mpv_create failed");
        free(ctx);
        return 0;
    }
    mpv_set_option_string(ctx->mpv, "config", "no");
    mpv_set_option_string(ctx->mpv, "vo", "gpu");
    mpv_set_option_string(ctx->mpv, "gpu-context", "android");
    // AO preference chain: mpv tries each in order until one
    // initializes, so a single AO's failure can no longer kill
    // playback outright (build-39; the Kotlin layer adds a final
    // ao=null silent retry on top of this).
    mpv_set_option_string(ctx->mpv, "ao", "audiotrack,aaudio,opensles");
    mpv_set_option_string(ctx->mpv, "hwdec", "mediacodec");
    mpv_set_option_string(ctx->mpv, "keep-open", "yes");
    mpv_set_option_string(ctx->mpv, "idle", "yes");
    mpv_set_option_string(ctx->mpv, "terminal", "no");
    mpv_set_option_string(ctx->mpv, "ytdl", "no");
    mpv_request_log_messages(ctx->mpv, "error");
    if (mpv_initialize(ctx->mpv) < 0) {
        LOGE("mpv_initialize failed");
        mpv_destroy(ctx->mpv);
        free(ctx);
        return 0;
    }
    jclass cls = (*env)->GetObjectClass(env, thiz);
    mid_on_event = (*env)->GetMethodID(env, cls, "onNativeEvent", "(II)V");
    mid_on_log = (*env)->GetMethodID(env, cls, "onNativeLog", "(Ljava/lang/String;)V");
    ctx->running = 1;
    pthread_create(&ctx->event_thread, NULL, event_thread_main, ctx);
    return (jlong) (intptr_t) ctx;
}

JNIEXPORT void JNICALL
Java_com_cjy_gallery_player_MpvEngine_nativeDestroy(JNIEnv *env, jobject thiz, jlong ptr) {
    MpvCtx *ctx = (MpvCtx *) (intptr_t) ptr;
    if (!ctx) return;
    ctx->running = 0;
    if (ctx->mpv) mpv_wakeup(ctx->mpv);
    pthread_join(ctx->event_thread, NULL);
    if (ctx->mpv) mpv_terminate_destroy(ctx->mpv);
    if (ctx->window) ANativeWindow_release(ctx->window);
    if (ctx->callback) (*env)->DeleteGlobalRef(env, ctx->callback);
    free(ctx);
}

JNIEXPORT void JNICALL
Java_com_cjy_gallery_player_MpvEngine_nativeAttachSurface(
        JNIEnv *env, jobject thiz, jlong ptr, jobject surface) {
    MpvCtx *ctx = (MpvCtx *) (intptr_t) ptr;
    if (!ctx || !ctx->mpv) return;
    // Detach mpv from the old window BEFORE releasing it: releasing
    // first left the VO rendering into freed memory (native crash
    // on surface swap / fold / pager swipe).
    if (ctx->window) {
        int64_t zero = 0;
        mpv_set_option(ctx->mpv, "wid", MPV_FORMAT_INT64, &zero);
        mpv_set_option_string(ctx->mpv, "vo", "null");
        ANativeWindow_release(ctx->window);
        ctx->window = NULL;
    }
    if (surface) {
        ctx->window = ANativeWindow_fromSurface(env, surface);
        int64_t wid = (int64_t) (intptr_t) ctx->window;
        mpv_set_option(ctx->mpv, "wid", MPV_FORMAT_INT64, &wid);
        mpv_set_option_string(ctx->mpv, "vo", "gpu");
    } else {
        int64_t wid = 0;
        mpv_set_option(ctx->mpv, "wid", MPV_FORMAT_INT64, &wid);
        mpv_set_option_string(ctx->mpv, "vo", "null");
    }
}

JNIEXPORT void JNICALL
Java_com_cjy_gallery_player_MpvEngine_nativeCommand(
        JNIEnv *env, jobject thiz, jlong ptr, jobjectArray args) {
    MpvCtx *ctx = (MpvCtx *) (intptr_t) ptr;
    if (!ctx || !ctx->mpv) return;
    jsize n = (*env)->GetArrayLength(env, args);
    const char **argv = (const char **) calloc(n + 1, sizeof(char *));
    jstring *strs = (jstring *) calloc(n > 0 ? n : 1, sizeof(jstring));
    for (jsize i = 0; i < n; i++) {
        strs[i] = (jstring) (*env)->GetObjectArrayElement(env, args, i);
        argv[i] = (*env)->GetStringUTFChars(env, strs[i], NULL);
    }
    argv[n] = NULL;
    mpv_command(ctx->mpv, argv);
    for (jsize i = 0; i < n; i++) {
        (*env)->ReleaseStringUTFChars(env, strs[i], argv[i]);
        (*env)->DeleteLocalRef(env, strs[i]);
    }
    free(strs);
    free(argv);
}

JNIEXPORT void JNICALL
Java_com_cjy_gallery_player_MpvEngine_nativeSetPropertyString(
        JNIEnv *env, jobject thiz, jlong ptr, jstring name, jstring value) {
    MpvCtx *ctx = (MpvCtx *) (intptr_t) ptr;
    if (!ctx || !ctx->mpv) return;
    const char *n = (*env)->GetStringUTFChars(env, name, NULL);
    const char *v = (*env)->GetStringUTFChars(env, value, NULL);
    mpv_set_property_string(ctx->mpv, n, v);
    (*env)->ReleaseStringUTFChars(env, name, n);
    (*env)->ReleaseStringUTFChars(env, value, v);
}

JNIEXPORT jstring JNICALL
Java_com_cjy_gallery_player_MpvEngine_nativeGetPropertyString(
        JNIEnv *env, jobject thiz, jlong ptr, jstring name) {
    MpvCtx *ctx = (MpvCtx *) (intptr_t) ptr;
    if (!ctx || !ctx->mpv) return NULL;
    const char *n = (*env)->GetStringUTFChars(env, name, NULL);
    char *v = mpv_get_property_string(ctx->mpv, n);
    (*env)->ReleaseStringUTFChars(env, name, n);
    if (!v) return NULL;
    jstring result = (*env)->NewStringUTF(env, v);
    mpv_free(v);
    return result;
}

JNIEXPORT jdouble JNICALL
Java_com_cjy_gallery_player_MpvEngine_nativeGetPropertyDouble(
        JNIEnv *env, jobject thiz, jlong ptr, jstring name) {
    MpvCtx *ctx = (MpvCtx *) (intptr_t) ptr;
    if (!ctx || !ctx->mpv) return -1;
    const char *n = (*env)->GetStringUTFChars(env, name, NULL);
    double v = -1;
    mpv_get_property(ctx->mpv, n, MPV_FORMAT_DOUBLE, &v);
    (*env)->ReleaseStringUTFChars(env, name, n);
    return v;
}

JNIEXPORT jint JNICALL
Java_com_cjy_gallery_player_MpvEngine_nativeGetPropertyInt(
        JNIEnv *env, jobject thiz, jlong ptr, jstring name) {
    MpvCtx *ctx = (MpvCtx *) (intptr_t) ptr;
    if (!ctx || !ctx->mpv) return -1;
    const char *n = (*env)->GetStringUTFChars(env, name, NULL);
    int64_t v = -1;
    mpv_get_property(ctx->mpv, n, MPV_FORMAT_INT64, &v);
    (*env)->ReleaseStringUTFChars(env, name, n);
    return (jint) v;
}

JNIEXPORT jboolean JNICALL
Java_com_cjy_gallery_player_MpvEngine_nativeGetPropertyBool(
        JNIEnv *env, jobject thiz, jlong ptr, jstring name) {
    MpvCtx *ctx = (MpvCtx *) (intptr_t) ptr;
    if (!ctx || !ctx->mpv) return JNI_FALSE;
    const char *n = (*env)->GetStringUTFChars(env, name, NULL);
    int v = 0;
    mpv_get_property(ctx->mpv, n, MPV_FORMAT_FLAG, &v);
    (*env)->ReleaseStringUTFChars(env, name, n);
    return v ? JNI_TRUE : JNI_FALSE;
}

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
#include <time.h>
#include <mpv/client.h>

#define LOG_TAG "MpvJni"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

typedef struct {
    mpv_handle *mpv;
    JavaVM *vm;
    jobject callback; // global ref to MpvEngine
    pthread_t event_thread;
    volatile int running;
    // Build-40 surface lifetime (root cause of the 2026-12-15 16:08
    // native crash): libmpv's Android gpu-context treats the "wid"
    // option as a Surface *jobject* and calls
    // ANativeWindow_fromSurface() on it from its VO thread. The old
    // code passed an ANativeWindow* pointer as wid, so mpv handed a
    // native pointer to JNI as if it were a Java object — CheckJNI
    // aborted in GetField (tombstone: libmpv.so ->
    // ANativeWindow_fromSurface -> CheckJNI::GetField). The build-39
    // audio fix let VO init actually run, which exposed this.
    //
    // Correct contract (same as mpv-android's MPVLib): wid is a
    // NewGlobalRef'd Surface jobject owned by us. The global ref
    // must stay alive until mpv's VO has torn down and can no longer
    // resolve it; deleting it earlier (or passing a Kotlin local
    // ref) leaves mpv holding a dangling jobject.
    jobject surface_ref; // global ref currently handed to mpv as wid
    // Refs whose VO teardown could not be confirmed in time. They
    // are only deleted in nativeDestroy, after mpv_terminate_destroy
    // has stopped every mpv thread — never while mpv might resolve
    // them. Bounded by surface churn during one engine lifetime.
    jobject *retired_refs;
    int retired_count;
    int retired_capacity;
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
        (*env)->DeleteGlobalRef(env, ctx->callback);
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
        (*env)->DeleteGlobalRef(env, ctx->callback);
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

static void retire_surface_ref(JNIEnv *env, MpvCtx *ctx, jobject ref) {
    if (!ref) return;
    if (ctx->retired_count >= ctx->retired_capacity) {
        int new_capacity = ctx->retired_capacity > 0 ? ctx->retired_capacity * 2 : 8;
        jobject *grown = (jobject *) realloc(
                ctx->retired_refs, new_capacity * sizeof(jobject));
        if (!grown) {
            // Cannot track it: deleting now would risk the exact
            // dangling-jobject crash this code exists to prevent.
            // A leaked global ref until process death is the safe
            // failure mode.
            LOGE("retired surface ref list grow failed; leaking ref safely");
            return;
        }
        ctx->retired_refs = grown;
        ctx->retired_capacity = new_capacity;
    }
    ctx->retired_refs[ctx->retired_count++] = ref;
    (void) env;
}

// Wait until mpv reports no active VO ("current-vo" empty), which
// only happens after the VO thread has uninitialized and released
// its ANativeWindow — i.e. after it can no longer resolve the old
// Surface jobject. mpv_set_option/set_property for wid/vo are
// processed by the core thread and VO reinit is deferred to the
// playloop, so the option set alone is NOT a synchronization
// barrier (the build-38 "wid=0 + vo=null before release" change
// assumed it was). Returns 1 when teardown is confirmed.
static int wait_vo_torn_down(MpvCtx *ctx, int timeout_ms) {
    struct timespec start;
    clock_gettime(CLOCK_MONOTONIC, &start);
    for (;;) {
        char *vo = mpv_get_property_string(ctx->mpv, "current-vo");
        int gone = (!vo || vo[0] == '\0');
        if (vo) mpv_free(vo);
        if (gone) return 1;
        struct timespec now;
        clock_gettime(CLOCK_MONOTONIC, &now);
        long elapsed_ms = (now.tv_sec - start.tv_sec) * 1000 +
                          (now.tv_nsec - start.tv_nsec) / 1000000;
        if (elapsed_ms >= timeout_ms) return 0;
        struct timespec pause = {0, 5 * 1000 * 1000};
        nanosleep(&pause, NULL);
    }
}

// Detach mpv from the current surface and dispose of its global
// ref safely: point wid/vo away first, confirm VO teardown, and
// only then DeleteGlobalRef. If teardown cannot be confirmed
// within the timeout (mpv wedged), retire the ref for deletion at
// destroy time instead of risking a dangling jobject.
static void detach_surface_locked(JNIEnv *env, MpvCtx *ctx) {
    if (!ctx->surface_ref) {
        int64_t zero = 0;
        mpv_set_option(ctx->mpv, "wid", MPV_FORMAT_INT64, &zero);
        return;
    }
    int64_t zero = 0;
    mpv_set_option(ctx->mpv, "wid", MPV_FORMAT_INT64, &zero);
    mpv_set_property_string(ctx->mpv, "vo", "null");
    jobject old = ctx->surface_ref;
    ctx->surface_ref = NULL;
    if (wait_vo_torn_down(ctx, 500)) {
        (*env)->DeleteGlobalRef(env, old);
    } else {
        LOGE("VO teardown not confirmed in 500ms; retiring surface ref");
        retire_surface_ref(env, ctx, old);
    }
}

JNIEXPORT void JNICALL
Java_com_cjy_gallery_player_MpvEngine_nativeDestroy(JNIEnv *env, jobject thiz, jlong ptr) {
    MpvCtx *ctx = (MpvCtx *) (intptr_t) ptr;
    if (!ctx) return;
    ctx->running = 0;
    if (ctx->mpv) mpv_wakeup(ctx->mpv);
    pthread_join(ctx->event_thread, NULL);
    // mpv_terminate_destroy stops every mpv thread (VO included);
    // only after it returns is it safe to delete surface global
    // refs unconditionally.
    if (ctx->mpv) mpv_terminate_destroy(ctx->mpv);
    if (ctx->surface_ref) (*env)->DeleteGlobalRef(env, ctx->surface_ref);
    for (int i = 0; i < ctx->retired_count; i++) {
        (*env)->DeleteGlobalRef(env, ctx->retired_refs[i]);
    }
    free(ctx->retired_refs);
    if (ctx->callback) (*env)->DeleteGlobalRef(env, ctx->callback);
    free(ctx);
}

// Returns JNI_TRUE when the requested state was applied (attached
// or cleanly detached), JNI_FALSE when a non-null surface failed
// validation — the Kotlin layer logs that to playback diagnostics
// and offers its retry path instead of crashing.
JNIEXPORT jboolean JNICALL
Java_com_cjy_gallery_player_MpvEngine_nativeAttachSurface(
        JNIEnv *env, jobject thiz, jlong ptr, jobject surface) {
    MpvCtx *ctx = (MpvCtx *) (intptr_t) ptr;
    if (!ctx || !ctx->mpv) return JNI_FALSE;
    if (!surface) {
        detach_surface_locked(env, ctx);
        return JNI_TRUE;
    }
    // Same surface re-attached (Compose effect + holder callback
    // both fire): nothing to do.
    if (ctx->surface_ref && (*env)->IsSameObject(env, surface, ctx->surface_ref)) {
        return JNI_TRUE;
    }
    // Validate before handing anything to mpv: a Surface whose
    // native peer is already released yields NULL here. We do not
    // keep the ANativeWindow — mpv acquires its own from the
    // jobject — this is purely a validity probe.
    ANativeWindow *probe = ANativeWindow_fromSurface(env, surface);
    if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
    if (!probe) {
        LOGE("attachSurface: surface failed validation (no native window)");
        return JNI_FALSE;
    }
    ANativeWindow_release(probe);
    jobject global = (*env)->NewGlobalRef(env, surface);
    if (!global) {
        LOGE("attachSurface: NewGlobalRef failed");
        if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
        return JNI_FALSE;
    }
    // Replace: fully detach the old surface (with VO-teardown
    // synchronization) before mpv ever sees the new wid.
    detach_surface_locked(env, ctx);
    ctx->surface_ref = global;
    int64_t wid = (int64_t) (intptr_t) global;
    mpv_set_option(ctx->mpv, "wid", MPV_FORMAT_INT64, &wid);
    mpv_set_property_string(ctx->mpv, "vo", "gpu");
    LOGI("attachSurface: wid set from global-ref'd Surface");
    return JNI_TRUE;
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

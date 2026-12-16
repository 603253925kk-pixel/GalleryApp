package com.cjy.gallery.subtitle

/** JNI bridge to whisper.cpp (libgallerywhisper.so). */
object WhisperJni {
    init {
        System.loadLibrary("gallerywhisper")
    }

    /** Called from native decode with 0..100 percent of the chunk. */
    fun interface ProgressListener {
        fun onProgress(pct: Int)
    }

    /**
     * Transcribes 16kHz mono float PCM. Returns JSON array of
     * {"startMs":..,"endMs":..,"text":".."} segments (relative to chunk start).
     * [progress] receives whisper's intra-chunk decode percentage so
     * the UI moves during a long window instead of sitting on the
     * window-start fraction (background-throttled turbo windows can
     * take minutes; a flat 30% reads as "stuck").
     */
    external fun transcribe(
        modelPath: String,
        pcm: FloatArray,
        nThreads: Int,
        language: String,
        progress: ProgressListener?
    ): String

    /** Frees the cached whisper context (model pages) when idle. */
    external fun releaseContext()

    /**
     * Asks an in-flight [transcribe] to stop at the next decode
     * checkpoint (whisper abort callback). Safe to call from any
     * thread; the flag clears on the next transcribe entry. The
     * caller must still treat the returned segments as discarded
     * when it requested the abort.
     */
    external fun requestAbort()

    /**
     * Detects the spoken language of a PCM chunk ("zh", "en", ...),
     * "" on failure. Used to lock the language for all slices of a
     * video after the first speech-bearing slice.
     */
    external fun detectLanguage(
        modelPath: String,
        pcm: FloatArray,
        nThreads: Int
    ): String
}

package com.cjy.gallery.subtitle

/** JNI bridge to whisper.cpp (libgallerywhisper.so). */
object WhisperJni {
    init {
        System.loadLibrary("gallerywhisper")
    }

    /**
     * Transcribes 16kHz mono float PCM. Returns JSON array of
     * {"startMs":..,"endMs":..,"text":".."} segments (relative to chunk start).
     */
    external fun transcribe(
        modelPath: String,
        pcm: FloatArray,
        nThreads: Int,
        language: String
    ): String

    /** Frees the cached whisper context (model pages) when idle. */
    external fun releaseContext()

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

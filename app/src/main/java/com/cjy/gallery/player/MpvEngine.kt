package com.cjy.gallery.player

import android.view.Surface
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.json.JSONArray

/**
 * Kotlin wrapper over the libmpv JNI binding ([mpv_jni.c]).
 * Used as the fallback playback engine for formats ExoPlayer cannot
 * handle (WMV/ASF, RM/RMVB, VOB/MPEG-PS, AVI/DivX, Ogg, MXF, WTV,
 * MKV with DTS/TrueHD audio, ProRes, ...).
 *
 * libmpv is LGPLv2.1+; see THIRD-PARTY-NOTICES.md.
 */
class MpvEngine {

    data class Track(
        val id: Int,
        val type: String, // video / audio / sub
        val title: String,
        val lang: String,
        val codec: String,
        val selected: Boolean
    )

    sealed interface Event {
        data object FileLoaded : Event
        data class EndFile(val reason: Int) : Event // 0=eof 4=error
        data object Seek : Event
        data object PlaybackRestart : Event
        data object VideoReconfig : Event
        data class LogError(val text: String) : Event
    }

    // All native calls are serialized on this lock and re-check the
    // handle inside it, so a destroy() racing a command/attach from
    // another thread can never call into a freed mpv context (the
    // native use-after-free behind the build-35 crash).
    private val lock = Any()
    private var ptr: Long = 0

    /** Optional synchronous event sink (thumbnail/probe latches). */
    @Volatile
    var onEvent: ((Event) -> Unit)? = null
    // M11: SharedFlow, not StateFlow — StateFlow conflates bursts (a
    // LogError could overwrite a pending FileLoaded) and dedupes equal
    // values (FileLoaded is a data object, so a second load never
    // emitted). Buffer 64 so native-thread bursts are not lost.
    private val _events = MutableSharedFlow<Event>(extraBufferCapacity = 64)
    val events: SharedFlow<Event> = _events.asSharedFlow()

    val isAvailable: Boolean get() = ptr != 0L

    fun create(): Boolean = synchronized(lock) {
        if (ptr != 0L) return@synchronized true
        ptr = runCatching { nativeCreate() }.getOrDefault(0L)
        ptr != 0L
    }

    fun destroy() {
        val p = synchronized(lock) {
            val current = ptr
            ptr = 0
            current
        }
        // Outside the lock: nativeDestroy joins the event thread,
        // which only emits to the flow / onEvent and never takes
        // this lock, so there is no deadlock; ptr==0 already makes
        // every other entry point a no-op.
        if (p != 0L) runCatching { nativeDestroy(p) }
    }

    /**
     * Attach (or detach with null) the render surface. Returns false
     * when a non-null surface failed native validation (build-40):
     * the native layer now hands mpv a global-ref'd Surface jobject
     * (mpv resolves it via ANativeWindow_fromSurface on its VO
     * thread) and only releases that ref after VO teardown is
     * confirmed — the old ANativeWindow*-as-wid path crashed in
     * CheckJNI. Callers should log + offer retry on false.
     */
    fun attachSurface(surface: Surface?): Boolean {
        if (surface != null && !surface.isValid) return false
        return synchronized(lock) {
            if (ptr == 0L) false
            else runCatching { nativeAttachSurface(ptr, surface) }
                .getOrDefault(false)
        }
    }

    fun loadFile(pathOrUrl: String) {
        command("loadfile", pathOrUrl, "replace")
    }

    fun command(vararg args: String) {
        synchronized(lock) {
            if (ptr != 0L) runCatching { nativeCommand(ptr, arrayOf(*args)) }
        }
    }

    fun setProperty(name: String, value: String) {
        synchronized(lock) {
            if (ptr != 0L) runCatching { nativeSetPropertyString(ptr, name, value) }
        }
    }

    fun getString(name: String): String? = synchronized(lock) {
        if (ptr != 0L) runCatching { nativeGetPropertyString(ptr, name) }
            .getOrNull() else null
    }

    fun getDouble(name: String): Double = synchronized(lock) {
        if (ptr != 0L) runCatching { nativeGetPropertyDouble(ptr, name) }
            .getOrDefault(-1.0) else -1.0
    }

    fun getInt(name: String): Int = synchronized(lock) {
        if (ptr != 0L) runCatching { nativeGetPropertyInt(ptr, name) }
            .getOrDefault(-1) else -1
    }

    fun getBool(name: String): Boolean = synchronized(lock) {
        ptr != 0L && runCatching { nativeGetPropertyBool(ptr, name) }
            .getOrDefault(false)
    }

    val positionMs: Long get() = (getDouble("time-pos") * 1000).toLong().coerceAtLeast(0)
    val durationMs: Long get() = (getDouble("duration") * 1000).toLong().coerceAtLeast(0)
    val isPaused: Boolean get() = getBool("pause")
    val videoWidth: Int get() = getInt("video-params/w")
    val videoHeight: Int get() = getInt("video-params/h")
    val videoCodec: String get() = getString("video-format") ?: ""
    val audioCodec: String get() = getString("audio-codec-name") ?: ""

    fun play() = setProperty("pause", "no")
    fun pause() = setProperty("pause", "yes")
    fun seekToMs(ms: Long) = command("seek", (ms / 1000.0).toString(), "absolute")
    fun setSpeed(speed: Float) = setProperty("speed", speed.toString())
    fun setVolume(volume: Float) = setProperty("volume", (volume * 100).toInt().toString())

    fun tracks(): List<Track> {
        val json = getString("track-list") ?: return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        Track(
                            id = o.optInt("id"),
                            type = o.optString("type"),
                            title = o.optString("title"),
                            lang = o.optString("lang"),
                            codec = o.optString("codec"),
                            selected = o.optBoolean("selected")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun selectAudioTrack(id: Int) = setProperty("aid", id.toString())
    fun selectSubtitleTrack(id: Int) = setProperty("sid", id.toString())
    fun disableSubtitles() = setProperty("sid", "no")
    fun addExternalSubtitle(path: String) = command("sub-add", path, "select")
    fun setSubtitleDelayMs(ms: Long) =
        setProperty("sub-delay", (ms / 1000.0).toString())

    // Called from the native event thread.
    @Suppress("unused")
    fun onNativeEvent(code: Int, arg1: Int) {
        val event = when (code) {
            1 -> Event.FileLoaded
            2 -> Event.EndFile(arg1)
            3 -> Event.Seek
            4 -> Event.PlaybackRestart
            5 -> Event.VideoReconfig
            else -> null
        }
        if (event != null) {
            _events.tryEmit(event)
            runCatching { onEvent?.invoke(event) }
        }
    }

    @Suppress("unused")
    fun onNativeLog(text: String) {
        val event = Event.LogError(text)
        _events.tryEmit(event)
        runCatching { onEvent?.invoke(event) }
    }

    private external fun nativeCreate(): Long
    private external fun nativeDestroy(ptr: Long)
    private external fun nativeAttachSurface(ptr: Long, surface: Surface?): Boolean
    private external fun nativeCommand(ptr: Long, args: Array<String>)
    private external fun nativeSetPropertyString(ptr: Long, name: String, value: String)
    private external fun nativeGetPropertyString(ptr: Long, name: String): String?
    private external fun nativeGetPropertyDouble(ptr: Long, name: String): Double
    private external fun nativeGetPropertyInt(ptr: Long, name: String): Int
    private external fun nativeGetPropertyBool(ptr: Long, name: String): Boolean

    companion object {
        @Volatile
        var libraryLoaded: Boolean = false
            private set

        init {
            libraryLoaded = runCatching {
                System.loadLibrary("mpv")
                System.loadLibrary("mpvjni")
                true
            }.getOrDefault(false)
        }
    }
}

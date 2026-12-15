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

    private var ptr: Long = 0
    // M11: SharedFlow, not StateFlow — StateFlow conflates bursts (a
    // LogError could overwrite a pending FileLoaded) and dedupes equal
    // values (FileLoaded is a data object, so a second load never
    // emitted). Buffer 64 so native-thread bursts are not lost.
    private val _events = MutableSharedFlow<Event>(extraBufferCapacity = 64)
    val events: SharedFlow<Event> = _events.asSharedFlow()

    val isAvailable: Boolean get() = ptr != 0L

    fun create(): Boolean {
        if (ptr != 0L) return true
        ptr = runCatching { nativeCreate() }.getOrDefault(0L)
        return ptr != 0L
    }

    fun destroy() {
        if (ptr != 0L) {
            nativeDestroy(ptr)
            ptr = 0
        }
    }

    fun attachSurface(surface: Surface?) {
        if (ptr != 0L) nativeAttachSurface(ptr, surface)
    }

    fun loadFile(pathOrUrl: String) {
        command("loadfile", pathOrUrl, "replace")
    }

    fun command(vararg args: String) {
        if (ptr != 0L) nativeCommand(ptr, arrayOf(*args))
    }

    fun setProperty(name: String, value: String) {
        if (ptr != 0L) nativeSetPropertyString(ptr, name, value)
    }

    fun getString(name: String): String? =
        if (ptr != 0L) nativeGetPropertyString(ptr, name) else null

    fun getDouble(name: String): Double =
        if (ptr != 0L) nativeGetPropertyDouble(ptr, name) else -1.0

    fun getInt(name: String): Int =
        if (ptr != 0L) nativeGetPropertyInt(ptr, name) else -1

    fun getBool(name: String): Boolean =
        ptr != 0L && nativeGetPropertyBool(ptr, name)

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
        if (event != null) _events.tryEmit(event)
    }

    @Suppress("unused")
    fun onNativeLog(text: String) {
        _events.tryEmit(Event.LogError(text))
    }

    private external fun nativeCreate(): Long
    private external fun nativeDestroy(ptr: Long)
    private external fun nativeAttachSurface(ptr: Long, surface: Surface?)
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

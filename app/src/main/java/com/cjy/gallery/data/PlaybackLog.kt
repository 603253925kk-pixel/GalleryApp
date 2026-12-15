package com.cjy.gallery.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Playback diagnostics journal: every engine decision (ExoPlayer vs
 * libmpv fallback, and why) and every playback error (ExoPlayer error
 * code name / mpv end-file reason + log tail) is recorded here and
 * surfaced in 设置 → 播放诊断， so a "won't play" report carries its
 * own evidence. Persisted to filesDir/playback-log.json (last 100).
 */
object PlaybackLog {

    data class Entry(
        val timeMs: Long,
        val file: String,
        val kind: String, // decision / error / fallback
        val detail: String
    ) {
        val timeLabel: String
            get() = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)
                .format(Date(timeMs))
    }

    private const val MAX = 100
    private val lock = Any()
    @Volatile
    private var cache: List<Entry>? = null

    private fun file(context: Context): File =
        File(context.filesDir, "playback-log.json")

    fun record(context: Context, fileName: String, kind: String, detail: String) {
        synchronized(lock) {
            val entries = (loadLocked(context) + Entry(
                System.currentTimeMillis(), fileName, kind, detail
            )).takeLast(MAX)
            cache = entries
            runCatching {
                val arr = JSONArray()
                entries.forEach { e ->
                    arr.put(
                        JSONObject()
                            .put("t", e.timeMs)
                            .put("f", e.file)
                            .put("k", e.kind)
                            .put("d", e.detail)
                    )
                }
                file(context).writeText(arr.toString())
            }
        }
    }

    fun decision(context: Context, fileName: String, engine: String, reason: String) =
        record(context, fileName, "decision", "$engine · $reason")

    fun error(context: Context, fileName: String, engine: String, detail: String) =
        record(context, fileName, "error", "$engine · $detail")

    fun entries(context: Context): List<Entry> = synchronized(lock) {
        loadLocked(context).reversed()
    }

    fun clear(context: Context) {
        synchronized(lock) {
            cache = emptyList()
            runCatching { file(context).delete() }
        }
    }

    private fun loadLocked(context: Context): List<Entry> {
        cache?.let { return it }
        val loaded = runCatching {
            val f = file(context)
            if (!f.exists()) return@runCatching emptyList()
            val arr = JSONArray(f.readText())
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        Entry(
                            o.optLong("t"), o.optString("f"),
                            o.optString("k"), o.optString("d")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
        cache = loaded
        return loaded
    }
}

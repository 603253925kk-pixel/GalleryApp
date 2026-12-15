package com.cjy.gallery.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Persisted results of the background analysis (duplicate groups +
 * smart-cleanup categories), keyed by file path / uri string so the
 * 重复项 and 智能清理 screens open instantly with last run's
 * numbers while [AnalysisWorker] refreshes them in the background.
 */
object AnalysisCache {

    data class Snapshot(
        val lastRunMs: Long,
        val dupGroups: List<DuplicateGroup>,
        val cleanup: List<Cleanup.Category>
    ) {
        val lastRunLabel: String
            get() = if (lastRunMs <= 0) "尚未检测"
            else "上次检测 " + SimpleDateFormat("HH:mm", Locale.US)
                .format(Date(lastRunMs))
    }

    private fun file(context: Context): File =
        File(context.filesDir, "analysis-cache.json")

    private fun keyOf(item: MediaItem): String = item.filePath ?: item.uri.toString()

    fun save(
        context: Context,
        dupGroups: List<DuplicateGroup>,
        cleanup: List<Cleanup.Category>
    ) {
        runCatching {
            val root = JSONObject()
            root.put("lastRun", System.currentTimeMillis())
            val dupArr = JSONArray()
            dupGroups.forEach { g ->
                dupArr.put(
                    JSONObject()
                        .put("kind", g.kind)
                        .put(
                            "keep",
                            g.items.firstOrNull { it.id == g.recommendedKeepId }
                                ?.let { keyOf(it) } ?: ""
                        )
                        .put(
                            "paths",
                            JSONArray().apply { g.items.forEach { put(keyOf(it)) } }
                        )
                )
            }
            root.put("dup", dupArr)
            val cleanArr = JSONArray()
            cleanup.forEach { c ->
                cleanArr.put(
                    JSONObject()
                        .put("id", c.id)
                        .put("title", c.title)
                        .put(
                            "paths",
                            JSONArray().apply { c.items.forEach { put(keyOf(it)) } }
                        )
                        .put(
                            "pre",
                            JSONArray().apply {
                                c.items.filter { it.id in c.preselectedIds }
                                    .forEach { put(keyOf(it)) }
                            }
                        )
                )
            }
            root.put("cleanup", cleanArr)
            file(context).writeText(root.toString())
        }
    }

    /** Resolve the persisted snapshot against the live item list. */
    fun load(context: Context, items: List<MediaItem>): Snapshot? {
        val root = runCatching {
            val f = file(context)
            if (!f.exists()) return null
            JSONObject(f.readText())
        }.getOrNull() ?: return null
        val byKey = items.associateBy { keyOf(it) }
        fun resolve(arr: JSONArray?): List<MediaItem> {
            if (arr == null) return emptyList()
            return buildList {
                for (i in 0 until arr.length()) {
                    byKey[arr.optString(i)]?.let { add(it) }
                }
            }
        }
        val dupGroups = buildList {
            val arr = root.optJSONArray("dup") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val members = resolve(o.optJSONArray("paths"))
                if (members.size < 2) continue
                val keep = byKey[o.optString("keep")]?.id
                    ?: DuplicateDetector.recommendedKeep(members).id
                add(DuplicateGroup(members, o.optString("kind", "exact"), keep))
            }
        }
        val cleanup = buildList {
            val arr = root.optJSONArray("cleanup") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val members = resolve(o.optJSONArray("paths"))
                if (members.isEmpty()) continue
                val pre = resolve(o.optJSONArray("pre")).map { it.id }.toSet()
                add(
                    Cleanup.Category(
                        o.optString("id"), o.optString("title"), members, pre
                    )
                )
            }
        }
        return Snapshot(root.optLong("lastRun"), dupGroups, cleanup)
    }
}

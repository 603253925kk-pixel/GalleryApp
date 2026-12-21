package com.cjy.gallery.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

/**
 * Scan-completeness bookkeeping: how many media files each source
 * contributed, what was skipped and why, and live scan progress.
 * Persisted so Settings → 扫描报告 can show the last scan's numbers
 * and the user can verify nothing is missing.
 */
object ScanReport {

    data class Report(
        val mediaStoreCount: Int = 0,
        /** MEDIA_TYPE_NONE rows recovered by extension/sniff classification. */
        val noneRecovered: Int = 0,
        /** IMAGE/VIDEO rows rejected by extension/header validation. */
        val typeRejected: Int = 0,
        /** Media hidden as installed-game data (never shown). */
        val gameHidden: Int = 0,
        /** Orphan game-residue folders (uninstalled games' leftovers). */
        val gameResidueDirs: Int = 0,
        /** Total bytes across orphan game-residue folders. */
        val gameResidueBytes: Long = 0L,
        /** Files kept out of the organize queue by 合集保护. */
        val protectionSkipped: Int = 0,
        /** Protected folders that contain library files. */
        val protectionDirs: Int = 0,
        val walkCount: Int = 0,
        val safCount: Int = 0,
        val total: Int = 0,
        val dirsScanned: Int = 0,
        /** extension -> count of files skipped as non-media. */
        val skippedByExt: Map<String, Int> = emptyMap(),
        val lastScanMs: Long = 0L
    )

    data class Progress(
        val running: Boolean = false,
        val dirsScanned: Int = 0,
        val filesFound: Int = 0,
        val currentDir: String = ""
    )

    private val _progress = MutableStateFlow(Progress())
    val progress: StateFlow<Progress> = _progress

    private val _report = MutableStateFlow(Report())
    val report: StateFlow<Report> = _report

    private const val PREFS = "scan_report"
    private const val KEY = "report_json"

    fun setProgress(running: Boolean, dirs: Int, found: Int, dir: String = "") {
        _progress.value = Progress(running, dirs, found, dir)
    }

    fun load(context: Context): Report {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null) ?: return _report.value
        val parsed = runCatching {
            val o = JSONObject(raw)
            val skipped = mutableMapOf<String, Int>()
            val so = o.optJSONObject("skipped")
            if (so != null) {
                so.keys().forEach { k -> skipped[k] = so.optInt(k) }
            }
            Report(
                mediaStoreCount = o.optInt("mediaStore"),
                noneRecovered = o.optInt("noneRecovered"),
                typeRejected = o.optInt("typeRejected"),
                gameHidden = o.optInt("gameHidden"),
                gameResidueDirs = o.optInt("gameResidueDirs"),
                gameResidueBytes = o.optLong("gameResidueBytes"),
                protectionSkipped = o.optInt("protectionSkipped"),
                protectionDirs = o.optInt("protectionDirs"),
                walkCount = o.optInt("walk"),
                safCount = o.optInt("saf"),
                total = o.optInt("total"),
                dirsScanned = o.optInt("dirs"),
                skippedByExt = skipped,
                lastScanMs = o.optLong("lastScanMs")
            )
        }.getOrNull() ?: return _report.value
        _report.value = parsed
        return parsed
    }

    fun save(context: Context, report: Report) {
        _report.value = report
        val skipped = JSONObject()
        report.skippedByExt.entries
            .sortedByDescending { it.value }
            .take(40)
            .forEach { skipped.put(it.key, it.value) }
        val o = JSONObject()
            .put("mediaStore", report.mediaStoreCount)
            .put("noneRecovered", report.noneRecovered)
            .put("typeRejected", report.typeRejected)
            .put("gameHidden", report.gameHidden)
            .put("gameResidueDirs", report.gameResidueDirs)
            .put("gameResidueBytes", report.gameResidueBytes)
            .put("protectionSkipped", report.protectionSkipped)
            .put("protectionDirs", report.protectionDirs)
            .put("walk", report.walkCount)
            .put("saf", report.safCount)
            .put("total", report.total)
            .put("dirs", report.dirsScanned)
            .put("skipped", skipped)
            .put("lastScanMs", report.lastScanMs)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, o.toString()).apply()
        writeExternalSummary(context, report)
    }

    /**
     * Refresh only the game-recognition numbers (classification
     * runs on every reload, not just full scans) without touching
     * the last-scan timestamp or per-source counts.
     */
    fun updateGameStats(
        context: Context,
        gameHidden: Int,
        gameResidueDirs: Int,
        gameResidueBytes: Long
    ) {
        val cur = _report.value
        if (cur.gameHidden == gameHidden &&
            cur.gameResidueDirs == gameResidueDirs &&
            cur.gameResidueBytes == gameResidueBytes
        ) return
        save(
            context,
            cur.copy(
                gameHidden = gameHidden,
                gameResidueDirs = gameResidueDirs,
                gameResidueBytes = gameResidueBytes
            )
        )
    }

    /** Refresh only the 合集保护 numbers (same pattern as game stats). */
    fun updateProtectionStats(
        context: Context,
        protectionSkipped: Int,
        protectionDirs: Int
    ) {
        val cur = _report.value
        if (cur.protectionSkipped == protectionSkipped &&
            cur.protectionDirs == protectionDirs
        ) return
        save(
            context,
            cur.copy(
                protectionSkipped = protectionSkipped,
                protectionDirs = protectionDirs
            )
        )
    }

    /**
     * Mirror the report (plus orphan game dirs) into the app's
     * external files dir as scan-summary.json, so the numbers the
     * user sees in Settings can be verified from outside the app.
     */
    private fun writeExternalSummary(context: Context, report: Report) {
        runCatching {
            val dir = context.getExternalFilesDir(null) ?: return
            val orphans = org.json.JSONArray()
            GameDataDetector.orphanDirs.value.forEach { d ->
                orphans.put(
                    JSONObject()
                        .put("path", d.path)
                        .put("name", d.displayName)
                        .put("bytes", d.totalBytes)
                        .put("files", d.fileCount)
                        .put("media", d.mediaCount)
                        .put("reason", d.reason)
                )
            }
            val o = JSONObject()
                .put("mediaStore", report.mediaStoreCount)
                .put("noneRecovered", report.noneRecovered)
                .put("typeRejected", report.typeRejected)
                .put("gameHidden", report.gameHidden)
                .put("gameResidueDirs", report.gameResidueDirs)
                .put("gameResidueBytes", report.gameResidueBytes)
                .put("protectionSkipped", report.protectionSkipped)
                .put("protectionDirs", report.protectionDirs)
                .put("protectedFolders", org.json.JSONArray(ProtectedFolders.paths(context)))
                .put("walk", report.walkCount)
                .put("saf", report.safCount)
                .put("total", report.total)
                .put("dirs", report.dirsScanned)
                .put("lastScanMs", report.lastScanMs)
                .put("orphanGameDirs", orphans)
            java.io.File(dir, "scan-summary.json").writeText(o.toString())
        }
    }
}

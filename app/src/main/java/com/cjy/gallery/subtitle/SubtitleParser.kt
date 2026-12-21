package com.cjy.gallery.subtitle

import org.json.JSONArray

data class SubtitleCue(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    var translated: String? = null
)

enum class SubtitleMode { ORIGINAL, CHINESE, BILINGUAL }

object SubtitleParser {

    fun parse(content: String, fileName: String): List<SubtitleCue> {
        val lower = fileName.lowercase()
        return when {
            lower.endsWith(".srt") -> parseSrt(content)
            lower.endsWith(".vtt") -> parseVtt(content)
            lower.endsWith(".ass") || lower.endsWith(".ssa") -> parseAss(content)
            else -> parseSrt(content)
        }
    }

    private fun parseTimecode(tc: String): Long {
        // 00:01:23,456 or 00:01:23.456 or 01:23.456
        val cleaned = tc.trim().replace(',', '.')
        val parts = cleaned.split(":")
        return try {
            when (parts.size) {
                3 -> {
                    val h = parts[0].toLong()
                    val m = parts[1].toLong()
                    val secParts = parts[2].split(".")
                    val s = secParts[0].toLong()
                    val ms = if (secParts.size > 1) {
                        secParts[1].padEnd(3, '0').take(3).toLong()
                    } else 0
                    ((h * 60 + m) * 60 + s) * 1000 + ms
                }
                2 -> {
                    val m = parts[0].toLong()
                    val secParts = parts[1].split(".")
                    val s = secParts[0].toLong()
                    val ms = if (secParts.size > 1) {
                        secParts[1].padEnd(3, '0').take(3).toLong()
                    } else 0
                    (m * 60 + s) * 1000 + ms
                }
                else -> 0
            }
        } catch (e: Exception) {
            0
        }
    }

    private fun parseSrt(content: String): List<SubtitleCue> {
        val cues = mutableListOf<SubtitleCue>()
        val blocks = content.replace("\r\n", "\n").split("\n\n")
        for (block in blocks) {
            val lines = block.trim().lines().filter { it.isNotBlank() }
            if (lines.size < 2) continue
            val timeLineIdx = lines.indexOfFirst { it.contains("-->") }
            if (timeLineIdx < 0) continue
            val times = lines[timeLineIdx].split("-->")
            if (times.size != 2) continue
            val text = lines.drop(timeLineIdx + 1).joinToString("\n")
                .replace(Regex("<[^>]+>"), "").trim()
            if (text.isEmpty()) continue
            cues.add(
                SubtitleCue(
                    parseTimecode(times[0]),
                    parseTimecode(times[1]),
                    text
                )
            )
        }
        return cues.sortedBy { it.startMs }
    }

    private fun parseVtt(content: String): List<SubtitleCue> {
        val cues = mutableListOf<SubtitleCue>()
        val blocks = content.replace("\r\n", "\n").split("\n\n")
        for (block in blocks) {
            val lines = block.trim().lines().filter { it.isNotBlank() }
            val timeLineIdx = lines.indexOfFirst { it.contains("-->") }
            if (timeLineIdx < 0) continue
            val times = lines[timeLineIdx].split("-->")
            if (times.size != 2) continue
            val endPart = times[1].trim().split(" ").first()
            val text = lines.drop(timeLineIdx + 1).joinToString("\n")
                .replace(Regex("<[^>]+>"), "").trim()
            if (text.isEmpty()) continue
            cues.add(SubtitleCue(parseTimecode(times[0]), parseTimecode(endPart), text))
        }
        return cues.sortedBy { it.startMs }
    }

    private fun parseAss(content: String): List<SubtitleCue> {
        val cues = mutableListOf<SubtitleCue>()
        var inEvents = false
        var format: List<String> = emptyList()
        for (raw in content.lines()) {
            val line = raw.trim()
            if (line.startsWith("[Events]", ignoreCase = true)) {
                inEvents = true
                continue
            }
            if (line.startsWith("[")) {
                inEvents = false
                continue
            }
            if (!inEvents) continue
            if (line.startsWith("Format:", ignoreCase = true)) {
                format = line.substringAfter(":").split(",").map { it.trim().lowercase() }
                continue
            }
            if (line.startsWith("Dialogue:", ignoreCase = true)) {
                val payload = line.substringAfter(":").trim()
                val parts = payload.split(",", limit = 10)
                if (parts.size < 10) continue
                val startIdx = format.indexOf("start").takeIf { it >= 0 } ?: 1
                val endIdx = format.indexOf("end").takeIf { it >= 0 } ?: 2
                val textIdx = format.indexOf("text").takeIf { it >= 0 } ?: 9
                val text = parts[textIdx]
                    .replace(Regex("\\{[^}]*\\}"), "")
                    .replace("\\N", "\n")
                    .replace("\\n", "\n")
                    .trim()
                if (text.isEmpty()) continue
                cues.add(
                    SubtitleCue(
                        parseTimecode(parts[startIdx]),
                        parseTimecode(parts[endIdx]),
                        text
                    )
                )
            }
        }
        return cues.sortedBy { it.startMs }
    }

    fun cuesToJsonArray(cues: List<SubtitleCue>): JSONArray {
        val arr = JSONArray()
        cues.forEach { c ->
            arr.put(
                org.json.JSONObject()
                    .put("startMs", c.startMs)
                    .put("endMs", c.endMs)
                    .put("text", c.text)
                    .put("translated", c.translated ?: "")
            )
        }
        return arr
    }

    fun cuesToJson(cues: List<SubtitleCue>): String = cuesToJsonArray(cues).toString()

    fun cuesFromJson(json: String): List<SubtitleCue> {
        val arr = JSONArray(json)
        val out = mutableListOf<SubtitleCue>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(
                SubtitleCue(
                    o.optLong("startMs"),
                    o.optLong("endMs"),
                    o.optString("text"),
                    o.optString("translated").ifEmpty { null }
                )
            )
        }
        return out
    }

    /** Serializes cues as an SRT file (translated text when present and asked). */
    fun cuesToSrt(cues: List<SubtitleCue>, useTranslated: Boolean = false): String {
        fun tc(ms: Long): String {
            val h = ms / 3_600_000
            val m = (ms % 3_600_000) / 60_000
            val s = (ms % 60_000) / 1000
            val milli = ms % 1000
            return "%02d:%02d:%02d,%03d".format(h, m, s, milli)
        }
        val sb = StringBuilder()
        cues.forEachIndexed { i, c ->
            sb.append(i + 1).append('\n')
            sb.append(tc(c.startMs)).append(" --> ").append(tc(c.endMs)).append('\n')
            sb.append(if (useTranslated) c.translated ?: c.text else c.text).append("\n\n")
        }
        return sb.toString()
    }

    /**
     * Splits long cues into fine sentences for the tap-to-seek list
     * and prev/next stepping (2026-12-21): generated cues run ~30s
     * with several sentences merged, so list jumps landed coarsely.
     * Fine-cue times are interpolated by character proportion
     * inside the parent cue. On-screen display keeps the original
     * cues; only the list and stepping use these. The subtitle
     * cache files are never rewritten.
     */
    fun splitFineCues(cues: List<SubtitleCue>): List<SubtitleCue> {
        if (cues.isEmpty()) return cues
        val out = ArrayList<SubtitleCue>(cues.size * 2)
        for (cue in cues) {
            val segs = splitSegments(cue.text)
            if (segs.size <= 1) {
                out.add(cue)
                continue
            }
            val transSegs = cue.translated?.let {
                alignSegments(segs, splitSegments(it))
            }
            val totalChars = segs.sumOf { it.length }.coerceAtLeast(1)
            val span = (cue.endMs - cue.startMs).coerceAtLeast(0)
            var acc = 0
            segs.forEachIndexed { i, seg ->
                val start = cue.startMs + span * acc / totalChars
                acc += seg.length
                val end = if (i == segs.lastIndex) cue.endMs
                else cue.startMs + span * acc / totalChars
                out.add(
                    SubtitleCue(
                        start,
                        end.coerceAtLeast(start),
                        seg,
                        transSegs?.getOrNull(i)?.ifEmpty { null }
                    )
                )
            }
        }
        return out
    }

    private fun splitSegments(text: String): List<String> {
        val primary = splitAfter(
            text,
            charArrayOf('。', '！', '？', '；', '…', '!', '?', ';', '\n')
        )
        val out = ArrayList<String>()
        for (seg in primary) {
            // Still-long runs (no sentence punctuation) split at
            // clause commas so jumps stay reasonably fine. 24
            // chars ≈ one spoken clause; verified on real ASR
            // cues (7 cues -> 14 fine lines).
            if (seg.length > 24) {
                out.addAll(splitAfter(seg, charArrayOf('，', '、', ',')))
            } else {
                out.add(seg)
            }
        }
        // Merge punctuation-only fragments (e.g. the second … of
        // "……") into the previous segment.
        val merged = ArrayList<String>()
        for (raw in out) {
            val seg = raw.trim()
            if (seg.isEmpty()) continue
            if (merged.isNotEmpty() && seg.none { it.isLetterOrDigit() }) {
                merged[merged.lastIndex] = merged[merged.lastIndex] + seg
            } else {
                merged.add(seg)
            }
        }
        return merged
    }

    private fun splitAfter(text: String, delims: CharArray): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        for (ch in text) {
            sb.append(ch)
            if (ch in delims) {
                out.add(sb.toString())
                sb.clear()
            }
        }
        if (sb.isNotEmpty()) out.add(sb.toString())
        return out
    }

    /**
     * Pairs translation segments with text segments. Equal counts
     * pair by index; otherwise segments are grouped so each text
     * segment gets the translation covering the same character
     * fraction of the cue.
     */
    private fun alignSegments(
        textSegs: List<String>,
        transSegs: List<String>
    ): List<String> {
        if (transSegs.isEmpty()) return List(textSegs.size) { "" }
        if (transSegs.size == textSegs.size) return transSegs
        val textTotal = textSegs.sumOf { it.length }.coerceAtLeast(1)
        val transTotal = transSegs.sumOf { it.length }.coerceAtLeast(1)
        // Cumulative end fraction of each text segment; a
        // translation segment joins the text segment whose span
        // contains the translation segment's midpoint, which
        // spreads translations evenly instead of bunching them
        // at the start when counts differ.
        val textEnds = ArrayList<Double>(textSegs.size)
        var acc = 0
        for (seg in textSegs) {
            acc += seg.length
            textEnds.add(acc.toDouble() / textTotal)
        }
        val out = MutableList(textSegs.size) { StringBuilder() }
        var transStart = 0.0
        var transAcc = 0
        for (seg in transSegs) {
            transAcc += seg.length
            val transEnd = transAcc.toDouble() / transTotal
            val mid = (transStart + transEnd) / 2
            val idx = textEnds.indexOfFirst { mid <= it }
                .let { if (it < 0) textSegs.lastIndex else it }
            out[idx].append(seg)
            transStart = transEnd
        }
        return out.map { it.toString() }
    }
}

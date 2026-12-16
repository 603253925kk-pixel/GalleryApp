package com.cjy.gallery.subtitle

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

enum class AsrModel(
    val id: String,
    val label: String,
    val sizeLabel: String,
    /** Download sources in preference order: China-friendly mirror first. */
    val urls: List<String>,
    val fileName: String,
    val isSherpa: Boolean,
    val sizeBytes: Long,
    val sha256: String
) {
    TURBO(
        "turbo", "高质量（效果最好）", "约 547MB",
        listOf(
            "https://hf-mirror.com/ggerganov/whisper.cpp/resolve/main/ggml-large-v3-turbo-q5_0.bin",
            "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-large-v3-turbo-q5_0.bin"
        ),
        "ggml-large-v3-turbo-q5_0.bin", false,
        574_041_195L,
        "394221709cd5ad1f40c46e6031ca61bce88931e6e088c188294c6d5a55ffa7e2"
    ),
    SENSEVOICE(
        "sensevoice", "中文优先（推荐）", "约 155MB",
        listOf(
            "https://ghfast.top/https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17.tar.bz2",
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17.tar.bz2",
            "https://gh-proxy.com/https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17.tar.bz2"
        ),
        "sense-voice-int8", true,
        163_002_883L,
        "7d1efa2138a65b0b488df37f8b89e3d91a60676e416f515b952358d83dfd347e"
    ),
    BASE(
        "base", "省空间（下载最快）", "约 141MB",
        listOf(
            "https://hf-mirror.com/ggerganov/whisper.cpp/resolve/main/ggml-base.bin",
            "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base.bin"
        ),
        "ggml-base.bin", false,
        147_951_465L,
        "60ed5bc3dd14eea856493d334349b405782ddcaf0028d4b5df4088345fba2efe"
    )
}

object ModelManager {
    fun modelDir(context: Context): File =
        File(context.filesDir, "asr-models").apply { mkdirs() }

    fun modelFile(context: Context, model: AsrModel): File =
        File(modelDir(context), model.fileName)

    /**
     * M10: integrity-aware check, not mere existence. Sherpa installs
     * carry a ".install-ok" marker written after staged verification;
     * legacy installs are accepted only with plausible file sizes.
     * Whisper files must match the known exact size.
     */
    fun isDownloaded(context: Context, model: AsrModel): Boolean {
        val f = modelFile(context, model)
        return if (model.isSherpa) {
            val onnx = File(f, "model.int8.onnx")
            val tokens = File(f, "tokens.txt")
            val marker = File(f, ".install-ok")
            val plausible = onnx.exists() && onnx.length() > 10_000_000 &&
                tokens.exists() && tokens.length() > 0
            plausible && (!marker.exists() ||
                runCatching { marker.readText() }.getOrDefault("")
                    .trim().equals(model.sha256, ignoreCase = true))
        } else {
            f.exists() && (if (model.sizeBytes > 0) {
                f.length() == model.sizeBytes
            } else {
                f.length() > 1_000_000
            })
        }
    }

    /** Verifies a staged sherpa model dir before it replaces the live one. */
    private fun verifySherpaDir(dir: File): Boolean {
        val onnx = File(dir, "model.int8.onnx")
        val tokens = File(dir, "tokens.txt")
        return onnx.exists() && onnx.length() > 10_000_000 &&
            tokens.exists() && tokens.length() > 0
    }

    fun selectedModel(context: Context): AsrModel {
        val prefs = context.getSharedPreferences("subtitle_settings", Context.MODE_PRIVATE)
        val id = prefs.getString("asr_model", null)
        if (id != null) {
            return AsrModel.entries.firstOrNull { it.id == id } ?: AsrModel.SENSEVOICE
        }
        // First run (never chosen): prefer an already-downloaded model,
        // otherwise suggest the small Chinese-first model as quick start.
        return listOf(AsrModel.SENSEVOICE, AsrModel.BASE, AsrModel.TURBO)
            .firstOrNull { isDownloaded(context, it) } ?: AsrModel.SENSEVOICE
    }

    fun selectModel(context: Context, model: AsrModel) {
        context.getSharedPreferences("subtitle_settings", Context.MODE_PRIVATE)
            .edit().putString("asr_model", model.id).apply()
    }

    /**
     * Downloads via the resumable parallel engine (mirror-first).
     * The settings UI normally goes through DownloadController/WorkManager
     * so the download survives leaving the screen; this direct entry is
     * kept for in-process callers.
     */
    suspend fun download(
        context: Context,
        model: AsrModel,
        onProgress: (Float) -> Unit
    ): Result<Unit> = BlockDownloader.download(context, model) { st ->
        onProgress(st.fraction)
    }

    /**
     * Installs a verified download. M10: sherpa archives extract into a
     * staging dir, are verified there, and only then atomically replace
     * the live dir; the archive is deleted only after a successful
     * replace, so a mid-extract failure never destroys a working model.
     */
    fun installDownloaded(context: Context, model: AsrModel, downloaded: File) {
        val target = modelFile(context, model)
        if (model.isSherpa) {
            val staging = File(modelDir(context), model.fileName + ".staging")
            val backup = File(modelDir(context), model.fileName + ".backup")
            staging.deleteRecursively()
            staging.mkdirs()
            try {
                extractTarBz2(downloaded, staging)
                check(verifySherpaDir(staging)) { "解压后模型文件不完整" }
                File(staging, ".install-ok").writeText(model.sha256)
                backup.deleteRecursively()
                val hadTarget = target.exists()
                if (hadTarget) {
                    check(target.renameTo(backup)) { "旧模型移出失败" }
                }
                if (!staging.renameTo(target)) {
                    // Restore the previous model before failing.
                    if (hadTarget) backup.renameTo(target)
                    error("新模型替换失败")
                }
                backup.deleteRecursively()
                downloaded.delete()
            } catch (e: Exception) {
                staging.deleteRecursively()
                if (!target.exists() && backup.exists()) backup.renameTo(target)
                throw e
            }
            check(isDownloaded(context, model)) { "模型安装后校验失败" }
        } else {
            val tmpTarget = File(modelDir(context), model.fileName + ".installing")
            tmpTarget.delete()
            check(downloaded.renameTo(tmpTarget) || run {
                downloaded.copyTo(tmpTarget, overwrite = true); true
            }) { "模型文件移动失败" }
            if (model.sizeBytes > 0) {
                check(tmpTarget.length() == model.sizeBytes) { "模型文件大小不符" }
            }
            if (target.exists()) target.delete()
            check(tmpTarget.renameTo(target)) { "模型文件移动失败" }
            downloaded.delete() // no-op after rename; clears the copy case
        }
    }

    fun delete(context: Context, model: AsrModel) {
        modelFile(context, model).deleteRecursively()
    }

    private fun extractTarBz2(archive: File, destDir: File) {
        // Minimal tar.bz2 reader using commons-compress (bundled dependency).
        org.apache.commons.compress.archivers.tar.TarArchiveInputStream(
            org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream(
                archive.inputStream().buffered()
            )
        ).use { tar ->
            var entry = tar.nextEntry
            while (entry != null) {
                val name = entry.name.substringAfter('/', entry.name)
                if (!entry.isDirectory && name.isNotEmpty()) {
                    val out = File(destDir, name)
                    // Guard against path traversal in archive entries.
                    if (!out.canonicalPath.startsWith(destDir.canonicalPath)) continue
                    out.parentFile?.mkdirs()
                    out.outputStream().use { tar.copyTo(it) }
                }
                entry = tar.nextEntry
            }
        }
    }
}

object Transcriber {

    /** Cache key: media id + size + mtime + model id. */
    fun cacheFile(context: Context, cacheKey: String, model: AsrModel): File {
        val dir = File(context.filesDir, "subtitle-cache").apply { mkdirs() }
        val hash = MessageDigest.getInstance("MD5")
            .digest(cacheKey.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(dir, "$hash-${model.id}.json")
    }

    suspend fun transcribeVideo(
        context: Context,
        uri: android.net.Uri,
        cacheKey: String,
        headers: Map<String, String> = emptyMap(),
        // Background-generation checkpoints: reuse a previously extracted
        // WAV, resume recognition from a chunk offset with partial cues,
        // and let the caller pause (thermal/user) between chunks.
        preExtractedWav: File? = null,
        keepWav: Boolean = false,
        resumeFromMs: Long = 0L,
        initialCues: List<SubtitleCue> = emptyList(),
        pauseGate: (suspend () -> Unit)? = null,
        onChunkDone: ((offsetMs: Long, cuesSoFar: List<SubtitleCue>) -> Unit)? = null,
        onProgress: (stage: String, fraction: Float) -> Unit
    ): Result<List<SubtitleCue>> {
        val model = ModelManager.selectedModel(context)
        val cache = cacheFile(context, cacheKey, model)
        if (cache.exists()) {
            try {
                return Result.success(SubtitleParser.cuesFromJson(cache.readText()))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // M9: a corrupt cache must not poison this video forever —
                // delete it and regenerate below.
                cache.delete()
            }
        }
        if (!ModelManager.isDownloaded(context, model)) {
            return Result.failure(Exception("模型未下载，请先在设置里下载字幕模型"))
        }
        return withContext(Dispatchers.Default) {
            var wav: File? = null
            var senseRecognizer: OfflineRecognizer? = null
            try {
                pauseGate?.invoke()
                if (preExtractedWav != null && preExtractedWav.exists() &&
                    preExtractedWav.length() > 44
                ) {
                    // Checkpoint hit: audio already extracted by an
                    // earlier (possibly killed) run.
                    wav = preExtractedWav
                    onProgress("提取音频", 0.3f)
                } else {
                    onProgress("提取音频", 0f)
                    wav = AudioExtractor.extractToWav(context, uri, headers) { f ->
                        onProgress("提取音频", f * 0.3f)
                    } ?: return@withContext Result.failure(
                        Exception("音频提取失败（可能没有音轨）")
                    )
                    if (keepWav && preExtractedWav != null) {
                        // Persist extraction as the resume checkpoint.
                        runCatching {
                            preExtractedWav.parentFile?.mkdirs()
                            wav!!.copyTo(preExtractedWav, overwrite = true)
                            wav!!.delete()
                            wav = preExtractedWav
                        }
                    }
                }
                val wavFile = wav!!

                val durationMs = AudioExtractor.wavDurationMs(wavFile)
                // 5-minute slices + at most 4 ASR threads: generation runs
                // in the UI process, so leave cores and memory headroom
                // for scrolling/playback instead of saturating the SoC.
                val chunkMs = 5 * 60 * 1000L
                val cues = initialCues.toMutableList()
                var offset = resumeFromMs.coerceIn(0L, durationMs)
                val threads = (Runtime.getRuntime().availableProcessors() - 4).coerceIn(2, 4)

                senseRecognizer = if (model.isSherpa) {
                    val dir = ModelManager.modelFile(context, model)
                    val config = OfflineRecognizerConfig(
                        modelConfig = OfflineModelConfig(
                            senseVoice = OfflineSenseVoiceModelConfig(
                                model = File(dir, "model.int8.onnx").absolutePath,
                                language = "",
                                useInverseTextNormalization = true
                            ),
                            tokens = File(dir, "tokens.txt").absolutePath,
                            numThreads = threads,
                            provider = "cpu"
                        )
                    )
                    OfflineRecognizer(null, config)
                } else null

                while (offset < durationMs) {
                    coroutineContext.ensureActive()
                    pauseGate?.invoke()
                    val slice = AudioExtractor.readWavSlice(wavFile, offset, chunkMs)
                    if (slice.isEmpty()) break
                    onProgress(
                        "识别字幕",
                        0.3f + 0.7f * (offset.toFloat() / durationMs.coerceAtLeast(1))
                    )
                    if (model.isSherpa) {
                        // SenseVoice is a short-utterance model: feeding it
                        // minutes of audio at once blows up native memory
                        // and gets the process killed, which restarts the
                        // worker into the same chunk forever (progress
                        // stuck at 30%). Decode in 25s windows instead.
                        val recognizer = senseRecognizer!!
                        val windowSamples = 25 * 16000
                        var w = 0
                        while (w < slice.size) {
                            coroutineContext.ensureActive()
                            val end = minOf(w + windowSamples, slice.size)
                            val window = slice.copyOfRange(w, end)
                            val windowOffsetMs = offset + w * 1000L / 16000
                            val stream = recognizer.createStream()
                            try {
                                stream.acceptWaveform(window, 16000)
                                recognizer.decode(stream)
                                val result = recognizer.getResult(stream)
                                cues.addAll(
                                    senseVoiceToCues(
                                        result.text, result.tokens, result.timestamps,
                                        windowOffsetMs
                                    )
                                )
                            } finally {
                                runCatching { stream.release() }
                            }
                            w = end
                            val doneMs = offset + w * 1000L / 16000
                            onProgress(
                                "识别字幕",
                                0.3f + 0.7f * (doneMs.toFloat() / durationMs.coerceAtLeast(1))
                            )
                            onChunkDone?.invoke(doneMs, cues.toList())
                        }
                    } else {
                        // Whisper: decode in 60s sub-slices with a
                        // checkpoint after each. One 5-minute call
                        // holds the whole slice in native memory and
                        // writes no checkpoint until it returns — if
                        // the process is killed mid-call (LMK under
                        // memory pressure), every restart redoes the
                        // same slice and progress pins at 30%.
                        val modelPath = ModelManager.modelFile(context, model).absolutePath
                        val subSamples = 60 * 16000
                        var w = 0
                        while (w < slice.size) {
                            coroutineContext.ensureActive()
                            val end = minOf(w + subSamples, slice.size)
                            val sub = slice.copyOfRange(w, end)
                            val subOffsetMs = offset + w * 1000L / 16000
                            val json = WhisperJni.transcribe(modelPath, sub, threads, "auto")
                            val arr = JSONArray(json)
                            for (i in 0 until arr.length()) {
                                val o = arr.getJSONObject(i)
                                val text = o.optString("text").trim()
                                if (text.isEmpty()) continue
                                cues.add(
                                    SubtitleCue(
                                        subOffsetMs + o.optLong("startMs"),
                                        subOffsetMs + o.optLong("endMs"),
                                        text
                                    )
                                )
                            }
                            w = end
                            val doneMs = offset + w * 1000L / 16000
                            onProgress(
                                "识别字幕",
                                0.3f + 0.7f * (doneMs.toFloat() / durationMs.coerceAtLeast(1))
                            )
                            onChunkDone?.invoke(doneMs, cues.toList())
                        }
                    }
                    offset += chunkMs
                    onChunkDone?.invoke(offset, cues.toList())
                }
                // M9: atomic cache write (tmp + fsync + rename) so a
                // process death mid-write cannot create a corrupt cache.
                runCatching { writeCacheAtomic(cache, SubtitleParser.cuesToJson(cues)) }
                onProgress("完成", 1f)
                Result.success(cues)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            } finally {
                // M9: native resources and the temp wav are released on
                // every path, not just success. Background runs keep the
                // wav checkpoint (keepWav) so a killed process resumes
                // from recognition instead of re-extracting.
                runCatching { senseRecognizer?.release() }
                // Free the cached Whisper context too: its model
                // pages are the largest resident chunk we hold.
                if (!model.isSherpa) runCatching { WhisperJni.releaseContext() }
                if (!keepWav) runCatching { wav?.delete() }
            }
        }
    }

    private fun writeCacheAtomic(cache: File, text: String) {
        val tmp = File(cache.absolutePath + ".tmp")
        FileOutputStream(tmp).use { out ->
            out.write(text.toByteArray())
            out.fd.sync()
        }
        if (!tmp.renameTo(cache)) {
            tmp.copyTo(cache, overwrite = true)
            tmp.delete()
        }
    }

    private fun senseVoiceToCues(
        text: String,
        tokens: Array<String>,
        timestamps: FloatArray,
        offsetMs: Long
    ): List<SubtitleCue> {
        if (tokens.isEmpty() || timestamps.isEmpty()) {
            return if (text.isBlank()) emptyList()
            else listOf(SubtitleCue(offsetMs, offsetMs + 3000, text.trim()))
        }
        val cues = mutableListOf<SubtitleCue>()
        val sb = StringBuilder()
        var startSec = timestamps.first()
        var lastSec = timestamps.first()
        val punct = setOf("。", "！", "？", ".", "!", "?", "；", ";")
        tokens.forEachIndexed { i, tok ->
            sb.append(tok)
            lastSec = timestamps.getOrElse(i) { lastSec }
            val shouldBreak = punct.any { tok.endsWith(it) } || (lastSec - startSec > 6f)
            if (shouldBreak && sb.isNotBlank()) {
                cues.add(
                    SubtitleCue(
                        offsetMs + (startSec * 1000).toLong(),
                        offsetMs + ((lastSec + 0.5f) * 1000).toLong(),
                        sb.toString().trim()
                    )
                )
                sb.clear()
                startSec = timestamps.getOrElse(i + 1) { lastSec }
            }
        }
        if (sb.isNotBlank()) {
            cues.add(
                SubtitleCue(
                    offsetMs + (startSec * 1000).toLong(),
                    offsetMs + ((lastSec + 0.5f) * 1000).toLong(),
                    sb.toString().trim()
                )
            )
        }
        return cues
    }
}

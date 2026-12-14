package com.cjy.gallery.subtitle

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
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

    fun isDownloaded(context: Context, model: AsrModel): Boolean {
        val f = modelFile(context, model)
        return if (model.isSherpa) {
            File(f, "model.int8.onnx").exists() && File(f, "tokens.txt").exists()
        } else {
            f.exists() && f.length() > 1_000_000
        }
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

    /** Installs a verified download: extract (sherpa) or rename into place. */
    fun installDownloaded(context: Context, model: AsrModel, downloaded: File) {
        val target = modelFile(context, model)
        if (model.isSherpa) {
            target.mkdirs()
            extractTarBz2(downloaded, target)
            downloaded.delete()
            check(isDownloaded(context, model)) { "解压后模型文件不完整" }
        } else {
            if (target.exists()) target.delete()
            check(downloaded.renameTo(target)) { "模型文件移动失败" }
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
        onProgress: (stage: String, fraction: Float) -> Unit
    ): Result<List<SubtitleCue>> {
        val model = ModelManager.selectedModel(context)
        val cache = cacheFile(context, cacheKey, model)
        if (cache.exists()) {
            return try {
                Result.success(SubtitleParser.cuesFromJson(cache.readText()))
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
        if (!ModelManager.isDownloaded(context, model)) {
            return Result.failure(Exception("模型未下载，请先在设置里下载字幕模型"))
        }
        return withContext(Dispatchers.Default) {
            try {
                onProgress("提取音频", 0f)
                val wav = AudioExtractor.extractToWav(context, uri, headers) { f ->
                    onProgress("提取音频", f * 0.3f)
                } ?: return@withContext Result.failure(Exception("音频提取失败（可能没有音轨）"))

                val durationMs = AudioExtractor.wavDurationMs(wav)
                val chunkMs = 10 * 60 * 1000L
                val cues = mutableListOf<SubtitleCue>()
                var offset = 0L
                val threads = (Runtime.getRuntime().availableProcessors() - 2).coerceIn(2, 6)

                val senseRecognizer: OfflineRecognizer? = if (model.isSherpa) {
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
                    val slice = AudioExtractor.readWavSlice(wav, offset, chunkMs)
                    if (slice.isEmpty()) break
                    onProgress(
                        "识别字幕",
                        0.3f + 0.7f * (offset.toFloat() / durationMs.coerceAtLeast(1))
                    )
                    if (model.isSherpa) {
                        val stream = senseRecognizer!!.createStream()
                        stream.acceptWaveform(slice, 16000)
                        senseRecognizer.decode(stream)
                        val result = senseRecognizer.getResult(stream)
                        cues.addAll(senseVoiceToCues(result.text, result.tokens, result.timestamps, offset))
                        stream.release()
                    } else {
                        val modelPath = ModelManager.modelFile(context, model).absolutePath
                        val json = WhisperJni.transcribe(modelPath, slice, threads, "auto")
                        val arr = JSONArray(json)
                        for (i in 0 until arr.length()) {
                            val o = arr.getJSONObject(i)
                            val text = o.optString("text").trim()
                            if (text.isEmpty()) continue
                            cues.add(
                                SubtitleCue(
                                    offset + o.optLong("startMs"),
                                    offset + o.optLong("endMs"),
                                    text
                                )
                            )
                        }
                    }
                    offset += chunkMs
                }
                senseRecognizer?.release()
                wav.delete()
                cache.writeText(SubtitleParser.cuesToJson(cues))
                onProgress("完成", 1f)
                Result.success(cues)
            } catch (e: Exception) {
                Result.failure(e)
            }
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

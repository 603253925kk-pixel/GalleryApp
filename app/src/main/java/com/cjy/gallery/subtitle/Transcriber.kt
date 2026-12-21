package com.cjy.gallery.subtitle

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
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
    val sha256: String,
    /** Cloud models run on the Shanghai relay; nothing to download. */
    val isCloud: Boolean = false,
    /** Relay engine id for cloud models (see CloudAsrClient). */
    val cloudEngine: String? = null
) {
    CLOUD_LARGE(
        "cloud-large", "联网转写·服务器高精度", "服务器 Cohere 2B + 服务器翻译 · 精度最高",
        emptyList(), "", false, 0L, "",
        isCloud = true, cloudEngine = "whisper-large"
    ),
    CLOUD_TURBO(
        "cloud-turbo", "联网转写·服务器快速", "服务器 SenseVoice · 快一些，精度略低",
        emptyList(), "", false, 0L, "",
        isCloud = true, cloudEngine = "whisper-turbo"
    ),
    CLOUD_GEMINI(
        "cloud-gemini", "联网转写·Gemini", "速度快，露骨内容可能被拒",
        emptyList(), "", false, 0L, "",
        isCloud = true, cloudEngine = "gemini"
    ),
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
        if (model.isCloud) return true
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
        // Cloud models have no local files; modelFile() would point
        // at the models dir itself — never deleteRecursively that.
        if (model.isCloud) return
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

    /**
     * True when any model tier already produced cues for this
     * video. Same bar as generation's cache hit: the file must
     * parse to at least one cue — an empty cache counts as
     * "not generated" everywhere.
     */
    fun hasAnyCachedSubtitle(context: Context, cacheKey: String): Boolean {
        for (model in AsrModel.entries) {
            val f = cacheFile(context, cacheKey, model)
            if (!f.exists() || f.length() <= 2) continue
            val cues = runCatching { SubtitleParser.cuesFromJson(f.readText()) }
                .getOrDefault(emptyList())
            if (cues.isNotEmpty()) return true
        }
        return false
    }

    /**
     * Delete every generated-subtitle cache for this video (all
     * model tiers). After this, generation runs fresh instead of
     * hitting the old model's cache — the user's route to
     * regenerate with a newer model. Returns files deleted.
     */
    fun deleteCachedSubtitles(context: Context, cacheKey: String): Int {
        var deleted = 0
        for (model in AsrModel.entries) {
            val f = cacheFile(context, cacheKey, model)
            if (f.exists() && f.delete()) deleted++
        }
        return deleted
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
        // Queue items pin their model at enqueue time; without this
        // the worker validated item.modelId but recognition silently
        // used whatever the settings selection happened to be.
        modelOverride: AsrModel? = null,
        // Cloud models: relay job resume + translation request.
        cloudJobId: String? = null,
        onCloudJob: ((String) -> Unit)? = null,
        translate: Boolean = false,
        // User-cancel probe: checked by the progress ticker so a
        // cancel tap aborts the native decode promptly instead
        // of waiting out the current window (pauseGate alone only
        // runs between windows).
        isCancelled: () -> Boolean = { false },
        // Whisper language lock persistence across process death:
        // a resumed run reuses the locked language instead of
        // re-detecting (and possibly drifting) mid-video.
        initialLang: String? = null,
        onLangLocked: ((String) -> Unit)? = null,
        onProgress: (stage: String, fraction: Float) -> Unit
    ): Result<List<SubtitleCue>> {
        val model = modelOverride ?: ModelManager.selectedModel(context)
        val cache = cacheFile(context, cacheKey, model)
        if (cache.exists()) {
            try {
                val cached = SubtitleParser.cuesFromJson(cache.readText())
                if (cached.isNotEmpty()) return Result.success(cached)
                // Build-87: an empty cache (written by a run that
                // recognized nothing) poisoned the video forever —
                // every regenerate returned the empty success.
                // Treat it as a miss and regenerate below.
                cache.delete()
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
                    // earlier (possibly killed) run. Only announce
                    // the 30% extraction baseline on a fresh start:
                    // on resume the worker already published the
                    // real position, and forcing 0.3f here made the
                    // bar visibly regress (65% -> 30% -> 65%).
                    wav = preExtractedWav
                    if (resumeFromMs == 0L) onProgress("提取音频", 0.3f)
                } else {
                    onProgress("提取音频", 0f)
                    wav = AudioExtractor.extractToWav(context, uri, headers) { f ->
                        onProgress("提取音频", f * 0.3f)
                    } ?: return@withContext Result.failure(
                        Exception("音频提取失败（可能没有音轨）")
                    )
                    if (keepWav && preExtractedWav != null) {
                        // Persist extraction as the resume checkpoint.
                        // rename (same volume) instead of a full copy:
                        // a 2h WAV is ~230MB of pointless I/O.
                        runCatching {
                            preExtractedWav.parentFile?.mkdirs()
                            if (!wav!!.renameTo(preExtractedWav)) {
                                wav!!.copyTo(preExtractedWav, overwrite = true)
                                wav!!.delete()
                            }
                            wav = preExtractedWav
                        }
                    }
                }
                val wavFile = wav!!

                val durationMs = AudioExtractor.wavDurationMs(wavFile)
                val cues = initialCues.toMutableList()
                var offset = resumeFromMs.coerceIn(0L, durationMs)
                // Announce the recognition stage and the resume
                // baseline before the first (slow) window decode:
                // without this the UI sits on the extraction stage
                // at a stale fraction for the whole first window.
                onProgress(
                    "识别字幕",
                    0.3f + 0.7f * (offset.toFloat() / durationMs.coerceAtLeast(1))
                )

                if (model.isCloud) {
                    // Server-side recognition: upload the WAV once,
                    // poll the relay job. Progress maps into the
                    // same 30..95% band the local path uses.
                    val cloudCues = CloudAsrClient.transcribe(
                        wav = wavFile,
                        engine = model.cloudEngine ?: "whisper-large",
                        translate = translate,
                        existingJobId = cloudJobId,
                        onJobId = onCloudJob,
                        pauseGate = pauseGate
                    ) { f ->
                        onProgress("联网识别", 0.3f + 0.65f * f)
                    }
                    // Cloud results are whole-file; local partial
                    // cues never mix in (a model switch deletes the
                    // checkpoint at enqueue time).
                    val merged = cloudCues.sortedBy { it.startMs }
                    val clamped = mutableListOf<SubtitleCue>()
                    for (i in merged.indices) {
                        val nextStart = merged.getOrNull(i + 1)?.startMs ?: durationMs
                        val c = merged[i]
                        val newEnd = minOf(c.endMs, minOf(nextStart, durationMs))
                        if (newEnd > c.startMs) clamped.add(c.copy(endMs = newEnd))
                    }
                    // Build-87: zero cues is a result the user must
                    // see, not a silent success — and it must never
                    // be cached (the empty cache poisoned retries).
                    if (clamped.isEmpty()) {
                        return@withContext Result.failure(
                            Exception("没识别到语音：这条视频可能没有说话，或声音太小。可以换个模型再试")
                        )
                    }
                    runCatching { writeCacheAtomic(cache, SubtitleParser.cuesToJson(clamped)) }
                    onProgress("完成", 1f)
                    return@withContext Result.success(clamped)
                }
                // 6 threads on the 8-core target: Whisper turbo is
                // encoder-bound and generation speed is the user's
                // top complaint; 2 cores remain for UI/system.
                val threads = (Runtime.getRuntime().availableProcessors() - 2).coerceIn(2, 6)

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
                val whisperPath = if (model.isSherpa) "" else
                    ModelManager.modelFile(context, model).absolutePath

                // Single-layer windows read straight from the WAV:
                // SenseVoice 25s (short-utterance model; longer input
                // blows native memory), Whisper 30s (60s windows
                // under background throttling took minutes each —
                // the encoder phase emits no progress callbacks,
                // so the UI sat pinned at the window-start fraction
                // and cancel waited out the whole window). A
                // checkpoint is written after every window, so a
                // process kill loses at most one window.
                val windowMs = if (model.isSherpa) 25_000L else 30_000L
                // SenseVoice windows overlap by 1.5s so a word cut at
                // a boundary is still whole in the next window;
                // duplicates are dropped by time+text match below.
                val stepMs = if (model.isSherpa) 23_500L else windowMs
                // Whisper language locked after the first speech
                // window: per-slice auto-detection drifts on music
                // and invents foreign-language subtitles. A resumed
                // run starts from the persisted lock.
                var lockedLang: String? = initialLang
                // Learned per-window decode time (EMA) driving the
                // progress interpolation ticker below.
                var expectedWindowMs = 15_000L
                // Monotonic publish guard, seeded with the resume
                // baseline so interpolation can never regress
                // below the announced position. Guarded by a lock:
                // the native progress callback and the ticker
                // publish from different threads.
                var lastPublished =
                    0.3f + 0.7f * (offset.toFloat() / durationMs.coerceAtLeast(1))
                val publishLock = Any()
                fun publishProgress(fraction: Float) {
                    val f = fraction.coerceIn(0f, 1f)
                    synchronized(publishLock) {
                        if (f > lastPublished) {
                            lastPublished = f
                            onProgress("识别字幕", f)
                        }
                    }
                }

                while (offset < durationMs) {
                    coroutineContext.ensureActive()
                    pauseGate?.invoke()
                    val window = AudioExtractor.readWavSlice(wavFile, offset, windowMs)
                    if (window.isEmpty()) break
                    val windowStartMs = offset
                    // Silence/music-only windows: skip the decoder
                    // entirely (mel + encoder on silence is pure
                    // heat). Threshold is conservative so quiet
                    // speech still decodes.
                    val silent = rms(window) < 0.003f
                    if (!silent) {
                        if (model.isSherpa) {
                            val recognizer = senseRecognizer!!
                            val stream = recognizer.createStream()
                            try {
                                stream.acceptWaveform(window, 16000)
                                recognizer.decode(stream)
                                if (isCancelled()) {
                                    throw CancellationException("cancelled by user")
                                }
                                val result = recognizer.getResult(stream)
                                val fresh = senseVoiceToCues(
                                    result.text, result.tokens, result.timestamps,
                                    windowStartMs
                                )
                                for (cue in fresh) {
                                    // Overlap dedupe: a sentence cut
                                    // at the boundary appears as a
                                    // prefix in one window and whole
                                    // in the next — keep the longer.
                                    // Overlap can only involve the
                                    // last few cues; scanning the
                                    // whole list per cue is O(N^2)
                                    // on long videos.
                                    var idx = -1
                                    for (j in cues.size - 1 downTo maxOf(0, cues.size - 12)) {
                                        val prev = cues[j]
                                        if (kotlin.math.abs(prev.startMs - cue.startMs) < 800 &&
                                            (prev.text == cue.text ||
                                                cue.text.startsWith(prev.text) ||
                                                prev.text.startsWith(cue.text))
                                        ) {
                                            idx = j
                                            break
                                        }
                                    }
                                    if (idx < 0) {
                                        cues.add(cue)
                                    } else if (cue.text.length > cues[idx].text.length) {
                                        cues[idx] = cue
                                    }
                                }
                            } finally {
                                runCatching { stream.release() }
                            }
                        } else {
                            if (lockedLang == null) {
                                // Lock only on a real detection: an
                                // intro-music first window must not
                                // pin the whole video to per-slice
                                // auto-detection.
                                val detected = runCatching {
                                    WhisperJni.detectLanguage(whisperPath, window, threads)
                                }.getOrDefault("")
                                if (detected.isNotEmpty()) {
                                    lockedLang = detected
                                    onLangLocked?.invoke(detected)
                                }
                            }
                            // A cancel tapped during language
                            // detection must not be flushed by
                            // transcribe()'s abort-flag reset.
                            if (isCancelled()) {
                                throw CancellationException("cancelled by user")
                            }
                            // Intra-window progress + prompt cancel.
                            // whisper's progress callback only fires
                            // in the decode phase; the encoder phase
                            // of a throttled window emits nothing
                            // for minutes, pinning the UI at the
                            // window-start fraction (flat 30%). A
                            // ticker interpolates from elapsed time
                            // (expected window time learned by EMA)
                            // and polls the cancel flag, aborting
                            // the native decode via requestAbort.
                            val windowStartedAt = System.currentTimeMillis()
                            val ticker = kotlinx.coroutines.CoroutineScope(
                                Dispatchers.Default
                            ).launch {
                                while (true) {
                                    kotlinx.coroutines.delay(2_000)
                                    if (isCancelled()) {
                                        WhisperJni.requestAbort()
                                        break
                                    }
                                    val elapsed =
                                        System.currentTimeMillis() - windowStartedAt
                                    val withinFrac =
                                        (elapsed.toFloat() / expectedWindowMs)
                                            .coerceIn(0f, 0.92f)
                                    val within = windowStartMs +
                                        (windowMs * withinFrac).toLong()
                                    publishProgress(
                                        0.3f + 0.7f * (
                                            minOf(within, durationMs).toFloat() /
                                                durationMs.coerceAtLeast(1)
                                            )
                                    )
                                }
                            }
                            var lastPct = -1
                            val json = try {
                                WhisperJni.transcribe(
                                    whisperPath, window, threads, lockedLang ?: "auto"
                                ) { pct ->
                                    if (isCancelled()) WhisperJni.requestAbort()
                                    if (pct != lastPct) {
                                        lastPct = pct
                                        val within = windowStartMs +
                                            windowMs * pct / 100
                                        publishProgress(
                                            0.3f + 0.7f * (
                                                minOf(within, durationMs).toFloat() /
                                                    durationMs.coerceAtLeast(1)
                                                )
                                        )
                                    }
                                }
                            } finally {
                                ticker.cancel()
                            }
                            if (isCancelled()) {
                                throw CancellationException("cancelled by user")
                            }
                            val windowTookMs =
                                System.currentTimeMillis() - windowStartedAt
                            expectedWindowMs =
                                (expectedWindowMs * 2 + windowTookMs) / 3
                            val arr = JSONArray(json)
                            for (i in 0 until arr.length()) {
                                val o = arr.getJSONObject(i)
                                val text = o.optString("text").trim()
                                if (text.isEmpty()) continue
                                cues.add(
                                    SubtitleCue(
                                        windowStartMs + o.optLong("startMs"),
                                        windowStartMs + o.optLong("endMs"),
                                        text
                                    )
                                )
                            }
                        }
                    }
                    offset += stepMs
                    val doneMs = minOf(offset, durationMs)
                    publishProgress(
                        0.3f + 0.7f * (doneMs.toFloat() / durationMs.coerceAtLeast(1))
                    )
                    onChunkDone?.invoke(doneMs, cues.toList())
                }
                // Clamp cue ends so timestamps never overlap or run
                // past the media (SenseVoice pads ends by 0.5s).
                cues.sortBy { it.startMs }
                val clamped = mutableListOf<SubtitleCue>()
                for (i in cues.indices) {
                    val nextStart = cues.getOrNull(i + 1)?.startMs ?: durationMs
                    val c = cues[i]
                    val maxEnd = minOf(nextStart, durationMs)
                    val newEnd = minOf(c.endMs, maxEnd)
                    // A cue fully shadowed by the next start has no
                    // displayable interval; drop it instead of
                    // forcing an overlapping end time.
                    if (newEnd > c.startMs) clamped.add(c.copy(endMs = newEnd))
                }
                cues.clear()
                cues.addAll(clamped)
                // Build-87: same empty-result guard as the cloud
                // path — surface it, never cache it.
                if (cues.isEmpty()) {
                    return@withContext Result.failure(
                        Exception("没识别到语音：这条视频可能没有说话，或声音太小。可以换个模型再试")
                    )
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

    internal fun writeCacheAtomic(cache: File, text: String) {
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

    /** Root-mean-square level of a PCM window (0..1). */
    private fun rms(samples: FloatArray): Float {
        if (samples.isEmpty()) return 0f
        var sum = 0.0
        // Sample every 4th value: level estimate does not need
        // full precision and this runs per window.
        var i = 0
        var n = 0
        while (i < samples.size) {
            val v = samples[i].toDouble()
            sum += v * v
            n++
            i += 4
        }
        return kotlin.math.sqrt(sum / n.coerceAtLeast(1)).toFloat()
    }

    private fun senseVoiceToCues(
        text: String,
        tokens: Array<String>,
        timestamps: FloatArray,
        offsetMs: Long
    ): List<SubtitleCue> {
        if (tokens.isEmpty() || timestamps.isEmpty()) {
            val clean = text.replace(Regex("<\\|[^|]*\\|>"), "").trim()
            return if (clean.isBlank()) emptyList()
            else listOf(SubtitleCue(offsetMs, offsetMs + 3000, clean))
        }
        val cues = mutableListOf<SubtitleCue>()
        val sb = StringBuilder()
        var startSec = timestamps.first()
        var lastSec = timestamps.first()
        val punct = setOf("。", "！", "？", ".", "!", "?", "；", ";")
        tokens.forEachIndexed { i, tok ->
            // SenseVoice emits rich-text meta tokens (<|zh|>,
            // <|NEUTRAL|>, <|Speech|>, ...); they are model
            // internals, never subtitle text.
            if (tok.startsWith("<|")) return@forEachIndexed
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

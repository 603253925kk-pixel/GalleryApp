package com.cjy.gallery.subtitle

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Client for the self-hosted ASR relay on the Shanghai server
 * (faster-whisper large-v3/turbo + local NLLB translation, or
 * Gemini). The relay is tailnet-only; the phone reaches it over
 * Tailscale. Job-based: upload the WAV once, then poll — server
 * CPU inference is slow and must not hold one HTTP request open.
 * The job id is checkpointed by the caller so a process death
 * resumes polling the same server job instead of re-uploading.
 */
object CloudAsrClient {
    private const val BASE = "http://100.108.196.78:8790"

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.MINUTES)
        .build()

    private fun unreachable(e: Exception): IllegalStateException =
        IllegalStateException(
            "连不上上海服务器（请确认 Tailscale 已连接），可改用本地模型：${e.message}",
            e
        )

    suspend fun health(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            client.newCall(Request.Builder().url("$BASE/health").build())
                .execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    private suspend fun submit(wav: File, engine: String, translate: Boolean): String =
        withContext(Dispatchers.IO) {
            val url = "$BASE/jobs?engine=$engine&translate=${if (translate) 1 else 0}&language=auto"
            val body = wav.asRequestBody("audio/wav".toMediaType())
            val req = Request.Builder().url(url).post(body).build()
            val resp = try {
                client.newCall(req).execute()
            } catch (e: IOException) {
                throw unreachable(e)
            }
            resp.use {
                val text = it.body?.string().orEmpty()
                if (!it.isSuccessful) {
                    throw IllegalStateException("服务器拒绝任务（HTTP ${it.code}）：$text")
                }
                val id = runCatching { JSONObject(text).optString("jobId") }.getOrDefault("")
                if (id.isEmpty()) throw IllegalStateException("服务器未返回任务编号：$text")
                id
            }
        }

    private data class JobState(
        val status: String,
        val progress: Float,
        val stage: String,
        val error: String?
    )

    private suspend fun poll(jobId: String): JobState = withContext(Dispatchers.IO) {
        val req = Request.Builder().url("$BASE/jobs/$jobId").build()
        val resp = try {
            client.newCall(req).execute()
        } catch (e: IOException) {
            throw unreachable(e)
        }
        resp.use {
            val text = it.body?.string().orEmpty()
            if (it.code == 404) throw JobGoneException()
            if (!it.isSuccessful) {
                throw IllegalStateException("查询任务失败（HTTP ${it.code}）：$text")
            }
            val o = JSONObject(text)
            JobState(
                status = o.optString("status", "running"),
                progress = o.optDouble("progress", 0.0).toFloat().coerceIn(0f, 1f),
                stage = o.optString("stage", ""),
                error = o.optString("error").ifEmpty { null }
            )
        }
    }

    private class JobGoneException : Exception("job gone")

    private suspend fun result(jobId: String): List<SubtitleCue> = withContext(Dispatchers.IO) {
        val req = Request.Builder().url("$BASE/jobs/$jobId/result").build()
        val resp = try {
            client.newCall(req).execute()
        } catch (e: IOException) {
            throw unreachable(e)
        }
        resp.use {
            val text = it.body?.string().orEmpty()
            if (!it.isSuccessful) {
                throw IllegalStateException("取回字幕失败（HTTP ${it.code}）：$text")
            }
            val root = JSONObject(text)
            // Build-87: the relay flags a genuinely speechless
            // result; surface it as a clear message instead of
            // an empty success the player silently swallows.
            if (root.optBoolean("noSpeech")) {
                throw IllegalStateException(
                    "没识别到语音：这条视频可能没有说话，或声音太小。可以换个模型再试"
                )
            }
            val arr = root.optJSONArray("cues")
                ?: throw IllegalStateException("服务器返回的字幕为空")
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val t = o.optString("text").trim()
                    if (t.isEmpty()) continue
                    add(
                        SubtitleCue(
                            o.optLong("startMs"),
                            o.optLong("endMs"),
                            t,
                            o.optString("translated").ifEmpty { null }
                        )
                    )
                }
            }
        }
    }

    suspend fun cancel(jobId: String) {
        withContext(Dispatchers.IO) {
            runCatching {
                client.newCall(
                    Request.Builder().url("$BASE/jobs/$jobId").delete().build()
                ).execute().close()
            }
        }
    }

    /**
     * Runs one cloud transcription to completion. [existingJobId]
     * resumes polling a previously submitted job (process-death
     * resume); [onJobId] fires when a fresh job is created so the
     * caller can checkpoint it. [onProgress] receives 0..1 of the
     * server-side work. Throws IllegalStateException with a
     * user-readable message on relay errors.
     */
    suspend fun transcribe(
        wav: File,
        engine: String,
        translate: Boolean,
        existingJobId: String?,
        onJobId: ((String) -> Unit)?,
        pauseGate: (suspend () -> Unit)?,
        onProgress: (Float) -> Unit
    ): List<SubtitleCue> {
        var jobId: String = if (existingJobId.isNullOrEmpty()) {
            submit(wav, engine, translate).also { onJobId?.invoke(it) }
        } else {
            existingJobId
        }
        var resubmitted = false
        var pollFailures = 0
        try {
            while (true) {
                currentCoroutineContext().ensureActive()
                pauseGate?.invoke()
                val st = try {
                    poll(jobId).also { pollFailures = 0 }
                } catch (e: IllegalStateException) {
                    // Transient tailnet blips during a long server
                    // job must not fail the whole generation: ride
                    // out a few failed polls before giving up.
                    if (++pollFailures > 5) throw e
                    delay(10_000)
                    continue
                } catch (e: JobGoneException) {
                    // Server lost the job (restart/cleanup): resubmit
                    // once instead of failing the whole generation.
                    if (resubmitted) throw IllegalStateException("服务器任务已丢失，请重新生成")
                    resubmitted = true
                    jobId = submit(wav, engine, translate)
                    onJobId?.invoke(jobId)
                    continue
                }
                when (st.status) {
                    "done" -> {
                        onProgress(1f)
                        return result(jobId)
                    }
                    "error" -> throw IllegalStateException(
                        "服务器转写失败：${st.error ?: "未知错误"}"
                    )
                    else -> onProgress(st.progress)
                }
                delay(5_000)
            }
        } catch (e: CancellationException) {
            // User cancel (gate throws with this message) cancels the
            // server job too; a system stop must NOT, so the resume
            // can keep polling the same job.
            if (e.message == "cancelled by user") cancel(jobId)
            throw e
        }
    }
}

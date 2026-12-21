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
/**
 * A relay failure that is worth retrying automatically: HTTP
 * 5xx/408/429, connection resets/timeouts, malformed success
 * bodies, and a server job lost to a relay restart. The queue
 * backs off and retries these; every other failure (4xx,
 * no-speech, explicit job errors) stays a plain
 * [IllegalStateException] and fails immediately.
 */
class RetryableAsrException(
    message: String,
    cause: Throwable? = null,
    /** Server-provided Retry-After floor, when present. */
    val retryAfterMs: Long = 0L
) : IllegalStateException(message, cause)

object CloudAsrClient {
    private const val BASE = "http://100.108.196.78:8790"

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.MINUTES)
        .build()

    /** Polls get a longer read window: under relay CPU load a
     *  status response can legitimately take tens of seconds. */
    private val pollClient = client.newBuilder()
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    /** Continuous poll-failure stretch tolerated inside one
     *  attempt before the queue's retry budget is touched. */
    private const val POLL_OUTAGE_LIMIT_MS = 10 * 60 * 1000L

    /** Polls succeeding but progress frozen this long means the
     *  server job is wedged; hand back to the queue retry. */
    private const val PROGRESS_STALL_LIMIT_MS = 60 * 60 * 1000L

    /** Result fetch at the finish line: absorb brief blips here
     *  instead of spending a queue retry on them. */
    private suspend fun resultWithRetry(jobId: String): List<SubtitleCue> {
        var lastError: RetryableAsrException? = null
        repeat(3) {
            try {
                return result(jobId)
            } catch (e: RetryableAsrException) {
                lastError = e
                delay(5_000)
            }
        }
        throw lastError ?: RetryableAsrException("取回字幕失败")
    }

    private fun unreachable(e: Exception): RetryableAsrException =
        RetryableAsrException(
            "连不上上海服务器（请确认 Tailscale 已连接），可改用本地模型：${e.message}",
            e
        )

    /** HTTP statuses that mean "try again shortly", not "bad request". */
    private fun isRetryableHttp(code: Int): Boolean =
        code == 408 || code == 429 || code >= 500

    private fun retryAfterMs(headers: okhttp3.Headers): Long {
        val raw = headers["Retry-After"]?.trim()?.toLongOrNull() ?: return 0L
        // Delta-seconds form only; HTTP-date form is ignored (the
        // queue's own backoff still applies).
        return (raw * 1000L).coerceIn(0L, 300_000L)
    }

    private fun httpFailure(
        action: String,
        code: Int,
        body: String,
        headers: okhttp3.Headers
    ): IllegalStateException {
        val detail = body.replace(Regex("\\s+"), " ").trim().take(160)
        val message = "$action（HTTP $code）" +
            if (detail.isEmpty()) "" else "：$detail"
        return if (isRetryableHttp(code)) {
            RetryableAsrException(message, retryAfterMs = retryAfterMs(headers))
        } else {
            IllegalStateException(message)
        }
    }

    /**
     * Classify a relay job-level error. The relay reports job
     * errors as free text (no error codes), so only clearly
     * transient signatures retry; everything else is treated as
     * an explicit business failure and fails at once.
     */
    private fun jobFailure(error: String?, stage: String): IllegalStateException {
        val text = (error ?: "未知错误").trim()
        val lower = text.lowercase()
        val transientHttp = Regex("http\\s*(408|429|5\\d\\d)").containsMatchIn(lower)
        val transientText = listOf(
            "timeout", "timed out", "connection", "temporarily",
            "unavailable", "rate limit", "overloaded", "try again",
            "超时", "连接", "暂时", "限流", "过载"
        ).any { it in lower }
        val message = "服务器转写失败：$text"
        return if (stage != "cancelled" && (transientHttp || transientText)) {
            RetryableAsrException(message)
        } else {
            IllegalStateException(message)
        }
    }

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
                    throw httpFailure("服务器拒绝任务", it.code, text, it.headers)
                }
                val id = runCatching { JSONObject(text).optString("jobId") }.getOrDefault("")
                if (id.isEmpty()) {
                    // A 2xx without a job id is a relay/proxy glitch,
                    // not a bad request: let the queue retry it.
                    throw RetryableAsrException("服务器未返回任务编号：${text.take(160)}")
                }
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
            pollClient.newCall(req).execute()
        } catch (e: IOException) {
            throw unreachable(e)
        }
        resp.use {
            val text = it.body?.string().orEmpty()
            if (it.code == 404) throw JobGoneException()
            if (!it.isSuccessful) {
                throw httpFailure("查询任务失败", it.code, text, it.headers)
            }
            val o = try {
                JSONObject(text)
            } catch (e: Exception) {
                throw RetryableAsrException("服务器返回的任务状态无法解析", e)
            }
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
            if (it.code == 404) throw JobGoneException()
            if (it.code == 409) {
                // Result raced the job state (or the relay is mid
                // restart): re-poll on the next queue retry.
                throw RetryableAsrException("字幕结果尚未就绪（HTTP 409）")
            }
            if (!it.isSuccessful) {
                throw httpFailure("取回字幕失败", it.code, text, it.headers)
            }
            val root = try {
                JSONObject(text)
            } catch (e: Exception) {
                throw RetryableAsrException("服务器返回的字幕无法解析", e)
            }
            // Build-87: the relay flags a genuinely speechless
            // result; surface it as a clear message instead of
            // an empty success the player silently swallows.
            // This is an explicit business result: never retried.
            if (root.optBoolean("noSpeech")) {
                throw IllegalStateException(
                    "没识别到语音：这条视频可能没有说话，或声音太小。可以换个模型再试"
                )
            }
            val arr = root.optJSONArray("cues")
                ?: throw RetryableAsrException("服务器返回的字幕为空")
            try {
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
            } catch (e: Exception) {
                throw RetryableAsrException("服务器返回的字幕无法解析", e)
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
        // Poll patience (2026-12-22 field report): a healthy
        // 40-minute server job failed with "timeout" because
        // every slow poll (relay CPU-saturated by concurrent
        // jobs, responses over the 30s read timeout) ended the
        // attempt and burned one of the queue's 5 retries; the
        // backoff ladder totals ~5 minutes, far shorter than a
        // queued long job. Poll failures are therefore absorbed
        // inside this loop: only a continuous 10-minute stretch
        // without one successful poll surfaces to the queue, and
        // a job whose progress has not moved for 60 minutes is
        // handed back as retryable (the checkpointed job id
        // resumes the same server job either way).
        var lastPollOkAt = System.currentTimeMillis()
        var lastProgress = -1f
        var lastProgressAt = lastPollOkAt
        try {
            while (true) {
                currentCoroutineContext().ensureActive()
                pauseGate?.invoke()
                val st = try {
                    poll(jobId).also {
                        lastPollOkAt = System.currentTimeMillis()
                    }
                } catch (e: RetryableAsrException) {
                    if (System.currentTimeMillis() - lastPollOkAt >
                        POLL_OUTAGE_LIMIT_MS
                    ) {
                        throw e
                    }
                    delay(5_000)
                    continue
                } catch (e: JobGoneException) {
                    // Server lost the job (restart/cleanup): resubmit
                    // once per attempt instead of failing outright.
                    // A second loss in the same attempt defers to the
                    // queue's backoff; the fresh job id checkpointed
                    // below is what the next attempt resumes from.
                    if (resubmitted) {
                        throw RetryableAsrException("服务器任务已丢失，等待自动重试")
                    }
                    resubmitted = true
                    jobId = submit(wav, engine, translate)
                    onJobId?.invoke(jobId)
                    continue
                }
                when (st.status) {
                    "done" -> {
                        onProgress(1f)
                        val cues = try {
                            resultWithRetry(jobId)
                        } catch (e: JobGoneException) {
                            if (resubmitted) {
                                throw RetryableAsrException("服务器任务已丢失，等待自动重试")
                            }
                            resubmitted = true
                            jobId = submit(wav, engine, translate)
                            onJobId?.invoke(jobId)
                            continue
                        }
                        return cues
                    }
                    "error" -> throw jobFailure(st.error, st.stage)
                    else -> {
                        if (st.progress != lastProgress) {
                            lastProgress = st.progress
                            lastProgressAt = System.currentTimeMillis()
                        } else if (System.currentTimeMillis() - lastProgressAt >
                            PROGRESS_STALL_LIMIT_MS
                        ) {
                            throw RetryableAsrException(
                                "服务器任务长时间无进展，等待自动重试"
                            )
                        }
                        onProgress(st.progress)
                    }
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

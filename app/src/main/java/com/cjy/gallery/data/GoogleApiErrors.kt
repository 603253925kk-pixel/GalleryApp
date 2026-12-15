package com.cjy.gallery.data

import org.json.JSONObject
import java.io.IOException

/**
 * Friendly translation of Google API failures (build-40).
 *
 * Raw Google error JSON must never reach the UI: users saw things
 * like `HTTP 400 {"error": {... "The user must have a Google Photos
 * account..."}}` dumped verbatim. Every Google HTTP failure is
 * converted here into a short Chinese message with guidance, plus a
 * permanent/transient classification for retry decisions.
 */
class GoogleApiException(
    message: String,
    /** True when retrying cannot help (auth, quota, missing account). */
    val permanent: Boolean,
    val httpCode: Int = 0
) : Exception(message)

object GoogleApiErrors {

    /** Builds a friendly exception from an HTTP status + Google error body. */
    fun fromHttp(service: String, code: Int, body: String): GoogleApiException {
        val (googleMessage, status, reason) = parseGoogleError(body)
        val haystack = (googleMessage + " " + status + " " + reason + " " + body)
            .lowercase()
        return when {
            haystack.contains("must have a google photos account") ||
                haystack.contains("google photos account") &&
                haystack.contains("set up") -> GoogleApiException(
                "这个谷歌账号还没有开通谷歌相册。先打开谷歌相册 App（或 photos.google.com）" +
                    "用这个账号登录一次开通，再回来导入或备份。",
                permanent = true, httpCode = code
            )
            code == 401 || haystack.contains("invalid credentials") ||
                haystack.contains("unauthenticated") -> GoogleApiException(
                "谷歌登录已过期，请重新连接账号。",
                permanent = true, httpCode = code
            )
            haystack.contains("storagequota") || haystack.contains("quotaexceeded") ||
                haystack.contains("storage quota") -> GoogleApiException(
                "谷歌云空间不足，请清理空间或升级存储后再试。",
                permanent = true, httpCode = code
            )
            code == 429 || haystack.contains("ratelimit") ||
                haystack.contains("rate limit") ||
                haystack.contains("resource_exhausted") -> GoogleApiException(
                "谷歌接口限流了，稍等几分钟再试。",
                permanent = false, httpCode = code
            )
            code == 403 || haystack.contains("permission") ||
                haystack.contains("insufficient") ||
                haystack.contains("permission_denied") -> GoogleApiException(
                "这个账号没有授权该功能，请断开后重新连接，并在谷歌页面允许全部权限。",
                permanent = true, httpCode = code
            )
            code == 404 -> GoogleApiException(
                "要找的内容不存在（可能已被删除或移动）。",
                permanent = true, httpCode = code
            )
            code == 400 -> GoogleApiException(
                "谷歌拒绝了这次请求（400" +
                    (googleMessage.takeIf { it.isNotEmpty() }
                        ?.let { "：${it.take(120)}" } ?: "") +
                    "）。稍后重试；一直失败请把这段话发给开发者。",
                permanent = false, httpCode = code
            )
            code in 500..599 -> GoogleApiException(
                "谷歌服务器暂时出错（$code），稍后重试。",
                permanent = false, httpCode = code
            )
            else -> GoogleApiException(
                "$service 出错（$code），稍后重试。",
                permanent = false, httpCode = code
            )
        }
    }

    /** Friendly message for any throwable; never returns raw JSON. */
    fun friendly(e: Throwable?): String {
        if (e == null) return "操作失败，请重试"
        if (e is GoogleApiException) return e.message ?: "操作失败，请重试"
        if (e is IOException) return "网络连接失败，检查网络或代理后重试。"
        val msg = e.message ?: return "操作失败，请重试"
        // Some legacy throw sites embed the raw body after a colon;
        // strip anything JSON-looking before showing.
        val jsonStart = msg.indexOf('{')
        val cleaned = if (jsonStart >= 0) {
            val head = msg.substring(0, jsonStart).trim().trimEnd(':', '：', ' ')
            val (googleMessage, _, _) = parseGoogleError(msg.substring(jsonStart))
            when {
                googleMessage.contains("Google Photos account", true) ->
                    "这个谷歌账号还没有开通谷歌相册。先打开谷歌相册 App（或 photos.google.com）" +
                        "用这个账号登录一次开通，再回来导入或备份。"
                googleMessage.isNotEmpty() ->
                    (if (head.isNotEmpty()) "$head：" else "") + googleMessage.take(120)
                head.isNotEmpty() -> head
                else -> "操作失败，请重试"
            }
        } else {
            msg
        }
        return cleaned.take(240)
    }

    /** Retry classification shared by the backup workers. */
    fun isPermanent(e: Throwable): Boolean {
        if (e is GoogleApiException) return e.permanent
        val msg = (e.message ?: "").lowercase()
        return msg.contains("登录已过期") || msg.contains("未连接") ||
            msg.contains("没有开通谷歌相册") ||
            msg.contains("401") || msg.contains("403") ||
            msg.contains("permission") || msg.contains("insufficient") ||
            msg.contains("授权") || msg.contains("storagequota") ||
            msg.contains("quotaexceeded") || msg.contains("空间不足")
    }

    /** Extracts (message, status, reason) from a Google error JSON body. */
    private fun parseGoogleError(body: String): Triple<String, String, String> {
        return runCatching {
            val root = JSONObject(body)
            val error = root.optJSONObject("error") ?: return Triple("", "", "")
            val message = error.optString("message")
            val status = error.optString("status")
            val reason = error.optJSONArray("errors")?.optJSONObject(0)
                ?.optString("reason") ?: ""
            Triple(message, status, reason)
        }.getOrDefault(Triple("", "", ""))
    }
}

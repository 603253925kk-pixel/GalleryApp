package com.cjy.gallery.data

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Google Drive via Drive API v3 REST.
 * Auth: Identity Authorization API (see [DriveAuth]); every call goes
 * through [executeAuthed] which silently refreshes the token once on 401.
 */
object DriveClient {

    const val BACKUP_FOLDER_NAME = "拉画相册备份"

    // M13: Drive's multipart upload limit is 5MB total; anything at or
    // above it must use the resumable protocol.
    private const val MULTIPART_LIMIT_BYTES = 5L * 1024 * 1024

    enum class SortOrder(val label: String, val orderBy: String) {
        RECENT("最近修改", "folder,modifiedTime desc"),
        OLDEST("最早修改", "folder,modifiedTime"),
        NAME("名称", "folder,name"),
        SIZE("大小", "folder,quotaBytesUsed desc")
    }

    data class FolderPage(val items: List<CloudItem>, val nextPageToken: String?)

    data class QuotaInfo(
        val usageBytes: Long,
        val limitBytes: Long,
        val accountEmail: String,
        val accountName: String
    )

    /** One file already in the backup folder (M12: keeps the Drive id). */
    data class BackupEntry(
        val sizeBytes: Long,
        val md5: String,
        val id: String = ""
    )

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(300, TimeUnit.SECONDS)
        .build()

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private fun authBuilder(context: Context, url: String): Request.Builder =
        Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${CloudStore.driveAccessToken(context)}")

    /**
     * Runs a request; on 401 refreshes the token silently and retries once.
     * Throws with a readable message when the token cannot be refreshed.
     */
    private suspend fun executeAuthed(
        context: Context,
        build: () -> Request
    ): Response {
        DriveAuth.ensureFreshToken(context)
        var resp = http.newCall(build()).execute()
        if (resp.code == 401) {
            resp.close()
            if (DriveAuth.refreshToken(context)) {
                resp = http.newCall(build()).execute()
            } else {
                CloudStore.setDriveAuthExpired(context, true)
                throw Exception("Google 登录已过期，请到云盘页重新连接")
            }
        }
        return resp
    }

    private suspend fun getJson(context: Context, url: String): JSONObject {
        executeAuthed(context) { authBuilder(context, url).build() }.use { resp ->
            val body = resp.body?.string() ?: "{}"
            if (!resp.isSuccessful) throw Exception("Drive ${resp.code}: ${body.take(200)}")
            return JSONObject(body)
        }
    }

    private fun parseFiles(json: JSONObject): List<CloudItem> {
        val files = json.optJSONArray("files") ?: return emptyList()
        val items = mutableListOf<CloudItem>()
        for (i in 0 until files.length()) {
            val o = files.getJSONObject(i)
            val mime = o.optString("mimeType")
            val isFolder = mime == "application/vnd.google-apps.folder"
            val isVideo = mime.startsWith("video/")
            val isImage = mime.startsWith("image/")
            if (!isFolder && !isVideo && !isImage) continue
            items.add(
                CloudItem(
                    id = o.optString("id"),
                    name = o.optString("name"),
                    isFolder = isFolder,
                    isVideo = isVideo,
                    sizeBytes = o.optString("size").toLongOrNull() ?: 0,
                    modifiedMs = parseRfc3339(o.optString("modifiedTime")),
                    path = o.optString("id"),
                    thumbUrl = o.optString("thumbnailLink").ifEmpty { null },
                    mimeType = mime
                )
            )
        }
        return items
    }

    private val listFields =
        "nextPageToken,files(id,name,mimeType,size,modifiedTime,thumbnailLink,videoMediaMetadata)"

    // H11: same media mime filter as search, so a folder whose first page
    // is mostly documents does not hide its photos/videos behind paging.
    private const val MEDIA_MIME_FILTER =
        "(mimeType contains 'image/' or mimeType contains 'video/' " +
            "or mimeType='application/vnd.google-apps.folder')"

    /** One page of folders + media inside [parentId] ("root" for top level). */
    suspend fun listFolderPage(
        context: Context,
        parentId: String,
        sort: SortOrder = SortOrder.RECENT,
        pageToken: String? = null
    ): Result<FolderPage> = withContext(Dispatchers.IO) {
        try {
            val q = "'$parentId' in parents and trashed=false and $MEDIA_MIME_FILTER"
            var token = pageToken
            var items: List<CloudItem> = emptyList()
            var next: String? = null
            // H11 safety net: if a page still yields no media (e.g. the
            // server ignored the filter), keep paging while a token exists.
            var pages = 0
            do {
                var url = "https://www.googleapis.com/drive/v3/files?q=${enc(q)}" +
                    "&fields=${enc(listFields)}&orderBy=${enc(sort.orderBy)}&pageSize=100"
                if (!token.isNullOrEmpty()) url += "&pageToken=${enc(token)}"
                val json = getJson(context, url)
                items = items + parseFiles(json)
                next = json.optString("nextPageToken").ifEmpty { null }
                token = next
                pages++
            } while (items.isEmpty() && next != null && pages < 10)
            Result.success(FolderPage(items, next))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** Back-compat single-page listing. */
    suspend fun listFolder(context: Context, parentId: String): Result<List<CloudItem>> =
        listFolderPage(context, parentId).map { it.items }

    /** Name search across the whole Drive (media + folders only). */
    suspend fun search(
        context: Context,
        query: String,
        sort: SortOrder = SortOrder.RECENT,
        pageToken: String? = null
    ): Result<FolderPage> = withContext(Dispatchers.IO) {
        try {
            val safe = query.replace("'", "\\'")
            val q = "name contains '$safe' and trashed=false and $MEDIA_MIME_FILTER"
            var url = "https://www.googleapis.com/drive/v3/files?q=${enc(q)}" +
                "&fields=${enc(listFields)}&orderBy=${enc(sort.orderBy)}&pageSize=100"
            if (!pageToken.isNullOrEmpty()) url += "&pageToken=${enc(pageToken)}"
            val json = getJson(context, url)
            Result.success(
                FolderPage(parseFiles(json), json.optString("nextPageToken").ifEmpty { null })
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun mediaUrl(fileId: String): String =
        "https://www.googleapis.com/drive/v3/files/$fileId?alt=media"

    fun authHeaders(context: Context): Map<String, String> =
        mapOf("Authorization" to "Bearer ${CloudStore.driveAccessToken(context)}")

    /** Account + storage quota from the about endpoint. */
    suspend fun quota(context: Context): Result<QuotaInfo> = withContext(Dispatchers.IO) {
        try {
            val json = getJson(
                context,
                "https://www.googleapis.com/drive/v3/about?fields=" +
                    enc("user(displayName,emailAddress),storageQuota(usage,limit)")
            )
            val quota = json.optJSONObject("storageQuota")
            val user = json.optJSONObject("user")
            val info = QuotaInfo(
                usageBytes = quota?.optString("usage")?.toLongOrNull() ?: 0,
                limitBytes = quota?.optString("limit")?.toLongOrNull() ?: 0,
                accountEmail = user?.optString("emailAddress") ?: "",
                accountName = user?.optString("displayName") ?: ""
            )
            CloudStore.saveDriveAccount(context, info.accountEmail, info.accountName)
            CloudStore.setDriveAuthExpired(context, false)
            Result.success(info)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** Creates (or returns) the backup folder under root. */
    suspend fun ensureBackupFolder(context: Context): Result<String> =
        withContext(Dispatchers.IO) {
            try {
                val q = "name='$BACKUP_FOLDER_NAME' " +
                    "and mimeType='application/vnd.google-apps.folder' and trashed=false"
                val searchUrl = "https://www.googleapis.com/drive/v3/files?q=${enc(q)}" +
                    "&fields=files(id)"
                val found = getJson(context, searchUrl)
                val existing = found.optJSONArray("files")?.optJSONObject(0)?.optString("id")
                if (!existing.isNullOrEmpty()) return@withContext Result.success(existing)

                val meta = JSONObject()
                    .put("name", BACKUP_FOLDER_NAME)
                    .put("mimeType", "application/vnd.google-apps.folder")
                    .toString()
                val created = executeAuthed(context) {
                    authBuilder(context, "https://www.googleapis.com/drive/v3/files")
                        .post(meta.toRequestBody("application/json".toMediaType()))
                        .build()
                }.use { resp ->
                    val body = resp.body?.string() ?: "{}"
                    if (!resp.isSuccessful) throw Exception("Drive ${resp.code}: ${body.take(200)}")
                    JSONObject(body)
                }
                Result.success(created.optString("id"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    /**
     * Index of files already in the backup folder, keyed by name. Each
     * name maps to ALL entries with that name (M12: same-name files from
     * different sources must not collapse into one), each keeping its
     * Drive id, size and MD5 for name+size+MD5 dedupe.
     */
    suspend fun backupIndex(
        context: Context,
        folderId: String
    ): Result<Map<String, List<BackupEntry>>> = withContext(Dispatchers.IO) {
        try {
            val map = mutableMapOf<String, MutableList<BackupEntry>>()
            var pageToken: String? = null
            do {
                val q = "'$folderId' in parents and trashed=false"
                var url = "https://www.googleapis.com/drive/v3/files?q=${enc(q)}" +
                    "&fields=${enc("nextPageToken,files(id,name,size,md5Checksum)")}&pageSize=500"
                if (!pageToken.isNullOrEmpty()) url += "&pageToken=${enc(pageToken)}"
                val json = getJson(context, url)
                val files = json.optJSONArray("files")
                if (files != null) {
                    for (i in 0 until files.length()) {
                        val o = files.getJSONObject(i)
                        map.getOrPut(o.optString("name")) { mutableListOf() }.add(
                            BackupEntry(
                                sizeBytes = o.optString("size").toLongOrNull() ?: 0,
                                md5 = o.optString("md5Checksum"),
                                id = o.optString("id")
                            )
                        )
                    }
                }
                pageToken = json.optString("nextPageToken").ifEmpty { null }
            } while (pageToken != null)
            Result.success(map)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Uploads [file] into [folderId] under [displayName] (H12: the Drive
     * name is explicit, never derived from a temp file name). Returns the
     * new Drive file id on success.
     */
    suspend fun uploadFile(
        context: Context,
        file: File,
        folderId: String,
        mimeType: String,
        displayName: String = file.name,
        onProgress: (Float) -> Unit = {}
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            if (file.length() >= MULTIPART_LIMIT_BYTES) {
                return@withContext uploadResumable(
                    context, file, folderId, mimeType, displayName, onProgress
                )
            }
            val meta = JSONObject()
                .put("name", displayName)
                .put("parents", JSONArray().put(folderId))
                .toString()
            val total = file.length().coerceAtLeast(1)
            var sent = 0L
            val fileBody = object : RequestBody() {
                override fun contentType() = mimeType.toMediaType()
                override fun contentLength(): Long = file.length()
                override fun writeTo(sink: okio.BufferedSink) {
                    file.inputStream().use { input: InputStream ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val r = input.read(buf)
                            if (r < 0) break
                            sink.write(buf, 0, r)
                            sent += r
                            onProgress(sent.toFloat() / total)
                        }
                    }
                }
            }
            val body = MultipartBody.Builder()
                .setType(MultipartBody.MIXED)
                .addPart(meta.toRequestBody("application/json; charset=UTF-8".toMediaType()))
                .addPart(fileBody)
                .build()
            val id = executeAuthed(context) {
                authBuilder(
                    context,
                    "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart"
                ).post(body).build()
            }.use { resp ->
                val text = resp.body?.string() ?: ""
                if (!resp.isSuccessful) {
                    throw Exception("Drive 上传失败 ${resp.code}: ${text.take(200)}")
                }
                runCatching { JSONObject(text).optString("id") }.getOrDefault("")
            }
            Result.success(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun parseRangeOffset(rangeHeader: String?): Long? {
        // "bytes=0-12345" -> next offset 12346. No header = nothing stored.
        if (rangeHeader.isNullOrEmpty()) return null
        return rangeHeader.substringAfterLast('-').toLongOrNull()?.plus(1)
    }

    private fun retryAfterMs(resp: Response, attempt: Int): Long {
        val header = resp.header("Retry-After")?.toLongOrNull()
        if (header != null && header > 0) return (header * 1000).coerceAtMost(60_000)
        return (1000L shl attempt.coerceAtMost(4)).coerceAtMost(30_000)
    }

    /**
     * Resumable upload for large files: 8MB chunks, session URI persisted
     * in CloudStore so an interrupted upload resumes after process death
     * (status query via a Content-Range probe).
     */
    suspend fun uploadResumable(
        context: Context,
        file: File,
        folderId: String,
        mimeType: String,
        displayName: String = file.name,
        onProgress: (Float) -> Unit = {}
    ): Result<String> = uploadResumableInternal(
        context, file, folderId, mimeType, displayName, onProgress, sessionRestarts = 0
    )

    private suspend fun uploadResumableInternal(
        context: Context,
        file: File,
        folderId: String,
        mimeType: String,
        displayName: String,
        onProgress: (Float) -> Unit,
        sessionRestarts: Int
    ): Result<String> = withContext(Dispatchers.IO) {
        var restarts = sessionRestarts
        try {
            val total = file.length()
            val sessionKey = "$displayName|$total|$folderId"
            var sessionUri = CloudStore.uploadSession(context, sessionKey)
            var offset = 0L
            var uploadedId = ""

            if (sessionUri.isNotEmpty()) {
                // Ask the server how much it already has.
                val status = http.newCall(
                    Request.Builder().url(sessionUri)
                        .header("Content-Range", "bytes */$total")
                        .put(ByteArray(0).toRequestBody(null))
                        .build()
                ).execute()
                status.use { resp ->
                    when (resp.code) {
                        308 -> {
                            // M14: offset comes only from the Range header;
                            // no Range means the server stored 0 bytes.
                            offset = parseRangeOffset(resp.header("Range")) ?: 0
                        }
                        200, 201 -> {
                            uploadedId = runCatching {
                                JSONObject(resp.body?.string() ?: "").optString("id")
                            }.getOrDefault("")
                            CloudStore.clearUploadSession(context, sessionKey)
                            onProgress(1f)
                            return@withContext Result.success(uploadedId)
                        }
                        else -> sessionUri = "" // expired session, start over
                    }
                }
            }

            if (sessionUri.isEmpty()) {
                val meta = JSONObject()
                    .put("name", displayName)
                    .put("parents", JSONArray().put(folderId))
                    .toString()
                sessionUri = executeAuthed(context) {
                    authBuilder(
                        context,
                        "https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable"
                    )
                        .header("X-Upload-Content-Type", mimeType)
                        .header("X-Upload-Content-Length", total.toString())
                        .post(meta.toRequestBody("application/json; charset=UTF-8".toMediaType()))
                        .build()
                }.use { resp ->
                    if (!resp.isSuccessful) {
                        throw Exception("Drive 创建上传会话失败 ${resp.code}")
                    }
                    resp.header("Location")
                        ?: throw Exception("Drive 未返回上传会话地址")
                }
                CloudStore.saveUploadSession(context, sessionKey, sessionUri)
                offset = 0
            }

            val chunkSize = 8 * 1024 * 1024
            RandomAccessFile(file, "r").use { raf ->
                while (offset < total) {
                    val end = minOf(offset + chunkSize, total)
                    val len = (end - offset).toInt()
                    val chunk = ByteArray(len)
                    raf.seek(offset)
                    raf.readFully(chunk)
                    // M14: per-chunk bounded retry; transient 5xx/429/IO
                    // must not abandon the whole file.
                    var attempt = 0
                    var chunkDone = false
                    while (!chunkDone) {
                        try {
                            val resp = http.newCall(
                                Request.Builder().url(sessionUri)
                                    .header("Content-Range", "bytes $offset-${end - 1}/$total")
                                    .put(chunk.toRequestBody(mimeType.toMediaType()))
                                    .build()
                            ).execute()
                            resp.use {
                                when (it.code) {
                                    308 -> {
                                        val newOffset = parseRangeOffset(it.header("Range"))
                                        if (newOffset != null && newOffset > offset) {
                                            offset = newOffset
                                            chunkDone = true
                                        } else if (attempt >= 4) {
                                            // Server keeps reporting no bytes
                                            // stored; fail this file rather
                                            // than loop forever.
                                            throw Exception("Drive 上传无进展（服务器未确认收到数据）")
                                        }
                                        // else: retry the same chunk
                                    }
                                    200, 201 -> {
                                        uploadedId = runCatching {
                                            JSONObject(it.body?.string() ?: "").optString("id")
                                        }.getOrDefault("")
                                        offset = total
                                        chunkDone = true
                                    }
                                    404, 410 -> {
                                        // Session expired mid-upload: restart
                                        // the session once, then give up.
                                        if (restarts >= 1) {
                                            throw Exception("Drive 上传会话已过期 ${it.code}")
                                        }
                                        restarts++
                                        CloudStore.clearUploadSession(context, sessionKey)
                                        throw SessionExpiredException()
                                    }
                                    429, 500, 502, 503, 504 -> {
                                        if (attempt >= 4) {
                                            throw Exception(
                                                "Drive 上传中断 ${it.code}: " +
                                                    (it.body?.string()?.take(200) ?: "")
                                            )
                                        }
                                        delay(retryAfterMs(it, attempt))
                                    }
                                    else -> throw Exception(
                                        "Drive 上传中断 ${it.code}: ${it.body?.string()?.take(200)}"
                                    )
                                }
                            }
                        } catch (e: SessionExpiredException) {
                            throw e
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: java.io.IOException) {
                            if (attempt >= 4) throw e
                            delay((1000L shl attempt.coerceAtMost(4)).coerceAtMost(30_000))
                        }
                        attempt++
                    }
                    onProgress(offset.toFloat() / total.coerceAtLeast(1))
                }
            }
            CloudStore.clearUploadSession(context, sessionKey)
            Result.success(uploadedId)
        } catch (e: SessionExpiredException) {
            // Session was cleared; start one fresh session (bounded).
            if (sessionRestarts >= 1) {
                Result.failure(Exception("Drive 上传会话反复过期，请重试"))
            } else {
                uploadResumableInternal(
                    context, file, folderId, mimeType, displayName, onProgress,
                    sessionRestarts + 1
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private class SessionExpiredException : Exception()

    /** True when [file] is a complete cached copy of a cloud item (H16). */
    fun isCacheValid(file: File, expectedSize: Long): Boolean =
        file.exists() && file.length() > 0 &&
            (expectedSize <= 0 || file.length() == expectedSize)

    /**
     * Streams a Drive file to a local destination (video fallback / cache).
     * H16: writes to a .tmp sibling, verifies the length against
     * [expectedSize] (or the response length), then renames — an
     * interrupted download can never poison the cache.
     */
    suspend fun downloadToFile(
        context: Context,
        fileId: String,
        dest: File,
        expectedSize: Long = -1,
        onProgress: (Float) -> Unit = {}
    ): Result<File> = withContext(Dispatchers.IO) {
        val tmp = File(dest.absolutePath + ".tmp")
        try {
            executeAuthed(context) { authBuilder(context, mediaUrl(fileId)).build() }
                .use { resp ->
                    if (!resp.isSuccessful) throw Exception("Drive 下载失败 ${resp.code}")
                    val body = resp.body ?: throw Exception("Drive 返回空内容")
                    val total = when {
                        expectedSize > 0 -> expectedSize
                        body.contentLength() > 0 -> body.contentLength()
                        else -> -1L
                    }
                    var done = 0L
                    dest.parentFile?.mkdirs()
                    FileOutputStream(tmp).use { out ->
                        body.byteStream().use { input ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val r = input.read(buf)
                                if (r < 0) break
                                out.write(buf, 0, r)
                                done += r
                                if (total > 0) onProgress(done.toFloat() / total)
                            }
                        }
                        out.fd.sync()
                    }
                    if (total > 0 && done != total) {
                        throw Exception("Drive 下载不完整（$done/$total 字节）")
                    }
                }
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            Result.success(dest)
        } catch (e: CancellationException) {
            tmp.delete()
            throw e
        } catch (e: Exception) {
            tmp.delete()
            Result.failure(e)
        }
    }

    /**
     * H15: streams a Drive file into [out] through [executeAuthed] (401
     * refresh + retry), verifying the byte count against [expectedSize]
     * when known. Returns the number of bytes written.
     */
    suspend fun downloadToOutputStream(
        context: Context,
        fileId: String,
        out: OutputStream,
        expectedSize: Long = -1,
        onProgress: (Float) -> Unit = {}
    ): Result<Long> = withContext(Dispatchers.IO) {
        try {
            var done = 0L
            executeAuthed(context) { authBuilder(context, mediaUrl(fileId)).build() }
                .use { resp ->
                    if (!resp.isSuccessful) throw Exception("Drive 下载失败 ${resp.code}")
                    val body = resp.body ?: throw Exception("Drive 返回空内容")
                    val total = when {
                        expectedSize > 0 -> expectedSize
                        body.contentLength() > 0 -> body.contentLength()
                        else -> -1L
                    }
                    body.byteStream().use { input ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val r = input.read(buf)
                            if (r < 0) break
                            out.write(buf, 0, r)
                            done += r
                            if (total > 0) onProgress(done.toFloat() / total)
                        }
                    }
                    if (total > 0 && done != total) {
                        throw Exception("Drive 下载不完整（$done/$total 字节）")
                    }
                }
            Result.success(done)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun parseRfc3339(s: String): Long {
        if (s.isEmpty()) return 0
        return try {
            java.time.Instant.parse(s).toEpochMilli()
        } catch (e: Exception) {
            0
        }
    }
}

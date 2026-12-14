package com.cjy.gallery.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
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
import java.io.InputStream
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

    data class BackupEntry(val sizeBytes: Long, val md5: String)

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

    /** One page of folders + media inside [parentId] ("root" for top level). */
    suspend fun listFolderPage(
        context: Context,
        parentId: String,
        sort: SortOrder = SortOrder.RECENT,
        pageToken: String? = null
    ): Result<FolderPage> = withContext(Dispatchers.IO) {
        try {
            val q = "'$parentId' in parents and trashed=false"
            var url = "https://www.googleapis.com/drive/v3/files?q=${enc(q)}" +
                "&fields=${enc(listFields)}&orderBy=${enc(sort.orderBy)}&pageSize=100"
            if (!pageToken.isNullOrEmpty()) url += "&pageToken=${enc(pageToken)}"
            val json = getJson(context, url)
            Result.success(
                FolderPage(parseFiles(json), json.optString("nextPageToken").ifEmpty { null })
            )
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
            val q = "name contains '$safe' and trashed=false and " +
                "(mimeType contains 'image/' or mimeType contains 'video/' " +
                "or mimeType='application/vnd.google-apps.folder')"
            var url = "https://www.googleapis.com/drive/v3/files?q=${enc(q)}" +
                "&fields=${enc(listFields)}&orderBy=${enc(sort.orderBy)}&pageSize=100"
            if (!pageToken.isNullOrEmpty()) url += "&pageToken=${enc(pageToken)}"
            val json = getJson(context, url)
            Result.success(
                FolderPage(parseFiles(json), json.optString("nextPageToken").ifEmpty { null })
            )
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
            Result.success(info)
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
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    /**
     * Index of files already in the backup folder, keyed by name, for
     * dedupe (name+size, or MD5 when available).
     */
    suspend fun backupIndex(
        context: Context,
        folderId: String
    ): Result<Map<String, BackupEntry>> = withContext(Dispatchers.IO) {
        try {
            val map = mutableMapOf<String, BackupEntry>()
            var pageToken: String? = null
            do {
                val q = "'$folderId' in parents and trashed=false"
                var url = "https://www.googleapis.com/drive/v3/files?q=${enc(q)}" +
                    "&fields=${enc("nextPageToken,files(name,size,md5Checksum)")}&pageSize=500"
                if (!pageToken.isNullOrEmpty()) url += "&pageToken=${enc(pageToken)}"
                val json = getJson(context, url)
                val files = json.optJSONArray("files")
                if (files != null) {
                    for (i in 0 until files.length()) {
                        val o = files.getJSONObject(i)
                        map[o.optString("name")] = BackupEntry(
                            sizeBytes = o.optString("size").toLongOrNull() ?: 0,
                            md5 = o.optString("md5Checksum")
                        )
                    }
                }
                pageToken = json.optString("nextPageToken").ifEmpty { null }
            } while (pageToken != null)
            Result.success(map)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** Multipart upload (small files). */
    suspend fun uploadFile(
        context: Context,
        file: File,
        folderId: String,
        mimeType: String,
        onProgress: (Float) -> Unit = {}
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            if (file.length() > 8L * 1024 * 1024) {
                return@withContext uploadResumable(context, file, folderId, mimeType, onProgress)
            }
            val meta = JSONObject()
                .put("name", file.name)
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
            executeAuthed(context) {
                authBuilder(
                    context,
                    "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart"
                ).post(body).build()
            }.use { resp ->
                if (!resp.isSuccessful) {
                    throw Exception("Drive 上传失败 ${resp.code}: ${resp.body?.string()?.take(200)}")
                }
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Resumable upload for large files: 8MB chunks, session URI persisted
     * in CloudStore so an interrupted upload resumes after process death
     * (status query via Content-Range bytes */total).
     */
    suspend fun uploadResumable(
        context: Context,
        file: File,
        folderId: String,
        mimeType: String,
        onProgress: (Float) -> Unit = {}
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val total = file.length()
            val sessionKey = "${file.name}|$total"
            var sessionUri = CloudStore.uploadSession(context, sessionKey)
            var offset = 0L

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
                            val range = resp.header("Range") // bytes=0-12345
                            offset = range?.substringAfterLast('-')?.toLongOrNull()
                                ?.plus(1) ?: 0
                        }
                        200, 201 -> {
                            CloudStore.clearUploadSession(context, sessionKey)
                            onProgress(1f)
                            return@withContext Result.success(Unit)
                        }
                        else -> sessionUri = "" // expired session, start over
                    }
                }
            }

            if (sessionUri.isEmpty()) {
                val meta = JSONObject()
                    .put("name", file.name)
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
                    val resp = http.newCall(
                        Request.Builder().url(sessionUri)
                            .header("Content-Range", "bytes $offset-${end - 1}/$total")
                            .put(chunk.toRequestBody(mimeType.toMediaType()))
                            .build()
                    ).execute()
                    resp.use {
                        when (it.code) {
                            308 -> {
                                val range = it.header("Range")
                                offset = range?.substringAfterLast('-')?.toLongOrNull()
                                    ?.plus(1) ?: end
                            }
                            200, 201 -> offset = total
                            else -> throw Exception(
                                "Drive 上传中断 ${it.code}: ${it.body?.string()?.take(200)}"
                            )
                        }
                    }
                    onProgress(offset.toFloat() / total.coerceAtLeast(1))
                }
            }
            CloudStore.clearUploadSession(context, sessionKey)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** Streams a Drive file to a local destination (video fallback / cache). */
    suspend fun downloadToFile(
        context: Context,
        fileId: String,
        dest: File,
        onProgress: (Float) -> Unit = {}
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            executeAuthed(context) { authBuilder(context, mediaUrl(fileId)).build() }
                .use { resp ->
                    if (!resp.isSuccessful) throw Exception("Drive 下载失败 ${resp.code}")
                    val body = resp.body ?: throw Exception("Drive 返回空内容")
                    val total = body.contentLength().coerceAtLeast(1)
                    var done = 0L
                    dest.parentFile?.mkdirs()
                    dest.outputStream().use { out ->
                        body.byteStream().use { input ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val r = input.read(buf)
                                if (r < 0) break
                                out.write(buf, 0, r)
                                done += r
                                onProgress(done.toFloat() / total)
                            }
                        }
                    }
                }
            Result.success(dest)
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

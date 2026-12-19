package com.cjy.gallery.data

import android.app.PendingIntent
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import android.accounts.Account
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Google Photos integration: Picker import + Library backup upload.
 *
 * Google no longer lets third-party apps read a user's whole Photos
 * library. The only sanctioned read path is the Photos Picker API: the
 * app creates a picking session, sends the user to Google's picker page,
 * then downloads exactly the items the user selected. Uploads go through
 * the Photos Library API with the append-only scope (this app can add
 * media and albums, never read or delete the rest of the library).
 *
 * Auth mirrors [DriveAuth]: Identity Authorization API, short-lived
 * access tokens, silent re-authorize on expiry. Tokens live in their own
 * EncryptedSharedPreferences ("photos_secrets") with photos_* keys, fully
 * separate from the Drive token in [CloudStore].
 */
object PhotosClient {

    val SCOPES = listOf(
        Scope("https://www.googleapis.com/auth/photospicker.mediaitems.readonly"),
        Scope("https://www.googleapis.com/auth/photoslibrary.appendonly")
    )

    private val REQUIRED_SCOPE_URIS = SCOPES.map { it.scopeUri }.toSet()

    const val BACKUP_ALBUM_TITLE = "拉画相册备份"
    const val IMPORT_IMAGE_PATH = "Pictures/拉画相册/谷歌相册导入/"
    const val IMPORT_VIDEO_PATH = "Movies/拉画相册/谷歌相册导入/"

    private const val PICKER_BASE = "https://photospicker.googleapis.com/v1"
    private const val LIBRARY_BASE = "https://photoslibrary.googleapis.com/v1"

    data class PickSession(val id: String, val pickerUri: String)

    data class PickedItem(
        val id: String,
        val baseUrl: String,
        val mimeType: String,
        val filename: String,
        val width: Int,
        val height: Int,
        val isVideo: Boolean
    )

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(300, TimeUnit.SECONDS)
        .build()

    // Single-flight silent refresh, same as DriveAuth.
    private val refreshMutex = Mutex()

    // ------------------------------------------------------------------
    // Token storage (own encrypted prefs, separate from CloudStore)
    // ------------------------------------------------------------------

    @Volatile
    private var cachedPrefs: SharedPreferences? = null

    private fun prefs(context: Context): SharedPreferences {
        val cached = cachedPrefs
        if (cached != null) return cached
        synchronized(this) {
            val again = cachedPrefs
            if (again != null) return again
            val appContext = context.applicationContext
            val created = try {
                val masterKey = MasterKey.Builder(appContext)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build()
                EncryptedSharedPreferences.create(
                    appContext,
                    "photos_secrets",
                    masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                )
            } catch (e: Exception) {
                appContext.getSharedPreferences("photos_secrets_fallback", Context.MODE_PRIVATE)
            }
            cachedPrefs = created
            return created
        }
    }

    private fun storedToken(context: Context): String =
        prefs(context).getString("photos_access_token", "") ?: ""

    private fun tokenExpiryMs(context: Context): Long =
        prefs(context).getLong("photos_token_expiry", 0L)

    private fun saveToken(context: Context, token: String) {
        // GMS may hand back a cached token; assume 55 min like DriveAuth.
        prefs(context).edit()
            .putString("photos_access_token", token)
            .putLong("photos_token_expiry", System.currentTimeMillis() + 3300_000L)
            .putBoolean("photos_auth_expired", false)
            .apply()
        if (accountEmail(context).isEmpty()) {
            CoroutineScope(Dispatchers.IO).launch { refreshAccountEmail(context) }
        }
    }

    private fun setExpired(context: Context, expired: Boolean) {
        prefs(context).edit().putBoolean("photos_auth_expired", expired).apply()
    }

    fun connected(context: Context): Boolean = storedToken(context).isNotEmpty()

    /** True when a token exists but silent refresh failed (revoked etc.). */
    fun authExpired(context: Context): Boolean =
        prefs(context).getBoolean("photos_auth_expired", false)

    fun accountEmail(context: Context): String =
        prefs(context).getString("photos_account_email", "") ?: ""

    /** Clears token, cached album id and the uploaded-keys set. */
    fun disconnect(context: Context) {
        prefs(context).edit()
            .remove("photos_access_token")
            .remove("photos_token_expiry")
            .remove("photos_auth_expired")
            .remove("photos_account_email")
            .remove("photos_album_id")
            .remove("photos_uploaded_keys")
            .apply()
    }

    /**
     * Best-effort account email fetch. The two Photos scopes do not include
     * openid/email, so userinfo usually answers 403 and the email stays
     * empty — the UI then just shows 已连接 without an address.
     */
    private suspend fun refreshAccountEmail(context: Context) {
        runCatching {
            val token = storedToken(context)
            if (token.isEmpty()) return
            val req = Request.Builder()
                .url("https://openidconnect.googleapis.com/v1/userinfo")
                .header("Authorization", "Bearer $token")
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return
                val email = JSONObject(resp.body?.string() ?: "{}").optString("email")
                if (email.isNotEmpty()) {
                    prefs(context).edit().putString("photos_account_email", email).apply()
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // Authorization (mirrors DriveAuth's public shape)
    // ------------------------------------------------------------------

    /**
     * @param selectAccount true for the account-switch flow: forces the
     * GMS account chooser via Prompt.SELECT_ACCOUNT (mirrors DriveAuth).
     */
    fun buildRequest(selectAccount: Boolean = false): AuthorizationRequest {
        val builder = AuthorizationRequest.builder().setRequestedScopes(SCOPES)
        if (selectAccount) {
            builder.setPrompt(AuthorizationRequest.Prompt.SELECT_ACCOUNT)
        }
        return builder.build()
    }

    /** Awaits a GMS Task without kotlinx-coroutines-play-services. */
    private suspend fun <T> Task<T>.awaitResult(): T =
        suspendCancellableCoroutine { cont ->
            addOnSuccessListener { if (cont.isActive) cont.resume(it) }
            addOnFailureListener { if (cont.isActive) cont.resumeWithException(it) }
            addOnCanceledListener { cont.cancel() }
        }

    /**
     * Account-switch revoke (mirrors DriveAuth.revokeAccess): GMS
     * revokeAccess clears the saved-account association, clearToken
     * drops the cached token, the OAuth endpoint is the fallback.
     * Local state is then cleared with disconnect() semantics — album
     * id and uploaded keys belong to the old account, so they must not
     * carry over to the new one.
     */
    suspend fun revokeAccess(context: Context): Boolean {
        val token = storedToken(context)
        val email = accountEmail(context)
        val client = Identity.getAuthorizationClient(context)

        var gmsOk = false
        try {
            val builder = RevokeAccessRequest.builder().setScopes(SCOPES)
            if (email.isNotEmpty()) {
                builder.setAccount(Account(email, "com.google"))
            }
            client.revokeAccess(builder.build()).awaitResult()
            gmsOk = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("PhotosClient", "GMS revokeAccess failed", e)
        }

        if (token.isNotEmpty()) {
            runCatching {
                client.clearToken(
                    ClearTokenRequest.builder().setToken(token).build()
                ).awaitResult()
            }
        }

        val endpointOk = if (!gmsOk && token.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val conn = java.net.URL("https://oauth2.googleapis.com/revoke")
                        .openConnection() as java.net.HttpURLConnection
                    conn.requestMethod = "POST"
                    conn.doOutput = true
                    conn.connectTimeout = 10_000
                    conn.readTimeout = 10_000
                    val body = "token=" + URLEncoder.encode(token, "UTF-8")
                    conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                    val code = conn.responseCode
                    conn.disconnect()
                    code in 200..299
                }.getOrDefault(false)
            }
        } else {
            false
        }

        disconnect(context)
        return gmsOk || endpointOk
    }

    fun hasRequiredScopes(result: AuthorizationResult): Boolean {
        val granted = result.grantedScopes.map { it.toString() }
        if (granted.isEmpty()) return true
        return granted.containsAll(REQUIRED_SCOPE_URIS)
    }

    /**
     * Silent access token: returns the stored token when fresh, otherwise
     * re-authorizes without UI. Returns null when user interaction is
     * required (first connect, consent revoked, partial grant) — the UI
     * then calls [authorizeIntent] and launches the consent screen.
     */
    suspend fun accessToken(context: Context): String? {
        val stored = storedToken(context)
        if (stored.isNotEmpty() &&
            tokenExpiryMs(context) - System.currentTimeMillis() > 60_000
        ) {
            return stored
        }
        return silentAuthorize(context)
    }

    /**
     * Runs authorize() for the connect flow. The Identity Authorization
     * API cannot hand back a plain Intent for its consent UI — it returns
     * a [PendingIntent] that the UI launches with
     * StartIntentSenderForResult (same pattern as the Drive connect card
     * in CloudScreens). Returns:
     *  - the PendingIntent when consent UI must be shown,
     *  - null when authorization already succeeded silently (token saved)
     *    or failed hard; distinguish via [connected] / [authExpired].
     * After the launcher returns, pass its result data to
     * [handleAuthorizeResult].
     */
    suspend fun authorizeIntent(
        context: Context,
        selectAccount: Boolean = false
    ): PendingIntent? =
        suspendCancellableCoroutine { cont ->
            try {
                Identity.getAuthorizationClient(context)
                    .authorize(buildRequest(selectAccount))
                    .addOnSuccessListener { result ->
                        val token = result.accessToken
                        when {
                            result.hasResolution() ->
                                if (cont.isActive) cont.resume(result.pendingIntent)
                            !token.isNullOrEmpty() && hasRequiredScopes(result) -> {
                                saveToken(context, token)
                                if (cont.isActive) cont.resume(null)
                            }
                            else -> {
                                setExpired(context, true)
                                if (cont.isActive) cont.resume(null)
                            }
                        }
                    }
                    .addOnFailureListener {
                        setExpired(context, true)
                        if (cont.isActive) cont.resume(null)
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                setExpired(context, true)
                if (cont.isActive) cont.resume(null)
            }
        }

    /** Parses the StartIntentSenderForResult data; true when a token was saved. */
    fun handleAuthorizeResult(context: Context, data: Intent?): Boolean {
        return try {
            val result = Identity.getAuthorizationClient(context)
                .getAuthorizationResultFromIntent(data)
            val token = result.accessToken
            if (!token.isNullOrEmpty() && hasRequiredScopes(result)) {
                saveToken(context, token)
                true
            } else {
                setExpired(context, true)
                false
            }
        } catch (e: Exception) {
            false
        }
    }

    private suspend fun silentAuthorize(context: Context): String? =
        refreshMutex.withLock {
            suspendCancellableCoroutine { cont ->
                try {
                    Identity.getAuthorizationClient(context)
                        .authorize(buildRequest())
                        .addOnSuccessListener { result ->
                            val token = result.accessToken
                            if (!result.hasResolution() && !token.isNullOrEmpty() &&
                                hasRequiredScopes(result)
                            ) {
                                saveToken(context, token)
                                if (cont.isActive) cont.resume(token)
                            } else {
                                setExpired(context, true)
                                if (cont.isActive) cont.resume(null)
                            }
                        }
                        .addOnFailureListener {
                            setExpired(context, true)
                            if (cont.isActive) cont.resume(null)
                        }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    setExpired(context, true)
                    if (cont.isActive) cont.resume(null)
                }
            }
        }

    // ------------------------------------------------------------------
    // HTTP plumbing (DriveClient-style: silent refresh + one 401 retry)
    // ------------------------------------------------------------------

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private suspend fun executeAuthed(
        context: Context,
        build: (String) -> Request
    ): Response {
        val token = accessToken(context)
            ?: throw Exception("谷歌相册登录已过期，请重新连接")
        var resp = http.newCall(build(token)).execute()
        if (resp.code == 401) {
            resp.close()
            val fresh = silentAuthorize(context)
                ?: throw Exception("谷歌相册登录已过期，请重新连接")
            resp = http.newCall(build(fresh)).execute()
        }
        return resp
    }

    private suspend fun getJson(context: Context, url: String): JSONObject {
        executeAuthed(context) { token ->
            Request.Builder().url(url).header("Authorization", "Bearer $token").build()
        }.use { resp ->
            val body = resp.body?.string() ?: "{}"
            if (!resp.isSuccessful) {
                throw GoogleApiErrors.fromHttp("谷歌相册", resp.code, body)
            }
            return JSONObject(body)
        }
    }

    private suspend fun postJson(context: Context, url: String, payload: JSONObject): JSONObject {
        executeAuthed(context) { token ->
            Request.Builder().url(url)
                .header("Authorization", "Bearer $token")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()
        }.use { resp ->
            val body = resp.body?.string() ?: "{}"
            if (!resp.isSuccessful) {
                throw GoogleApiErrors.fromHttp("谷歌相册", resp.code, body)
            }
            return JSONObject(body)
        }
    }

    // ------------------------------------------------------------------
    // Picker import
    // ------------------------------------------------------------------

    /** Creates a picking session (max 100 items per pick). */
    suspend fun createPickSession(context: Context): Result<PickSession> =
        withContext(Dispatchers.IO) {
            try {
                val payload = JSONObject().put(
                    "pickingConfig", JSONObject().put("maxItemCount", 100)
                )
                val json = postJson(context, "$PICKER_BASE/sessions", payload)
                val id = json.optString("id")
                val uri = json.optString("pickerUri")
                if (id.isEmpty() || uri.isEmpty()) {
                    throw Exception("谷歌相册没有返回选择器地址")
                }
                Result.success(PickSession(id, uri))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    /**
     * True once the user finished picking (mediaItemsSet). Transient
     * errors return false so the caller keeps polling; give the polling
     * loop a deadline on the UI side.
     */
    suspend fun pollSession(context: Context, sessionId: String): Boolean =
        withContext(Dispatchers.IO) {
            try {
                val json = getJson(context, "$PICKER_BASE/sessions/$sessionId")
                json.optBoolean("mediaItemsSet", false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
        }

    /**
     * All items the user picked in [sessionId] (paginated, 100 per page).
     * Throws on auth/HTTP failure — callers should catch and surface it.
     * Picked baseUrls stay valid for about an hour; download promptly.
     */
    suspend fun listPickedItems(context: Context, sessionId: String): List<PickedItem> =
        withContext(Dispatchers.IO) {
            val items = mutableListOf<PickedItem>()
            var pageToken: String? = null
            do {
                var url = "$PICKER_BASE/mediaItems?sessionId=${enc(sessionId)}&pageSize=100"
                if (!pageToken.isNullOrEmpty()) url += "&pageToken=${enc(pageToken)}"
                val json = getJson(context, url)
                val arr = json.optJSONArray("mediaItems")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val mf = o.optJSONObject("mediaFile")
                        val baseUrl = mf?.optString("baseUrl") ?: ""
                        if (baseUrl.isEmpty()) continue
                        val mime = mf?.optString("mimeType") ?: ""
                        val meta = mf?.optJSONObject("mediaFileMetadata")
                        items.add(
                            PickedItem(
                                id = o.optString("id"),
                                baseUrl = baseUrl,
                                mimeType = mime,
                                filename = mf?.optString("filename") ?: "",
                                width = meta?.optInt("width") ?: 0,
                                height = meta?.optInt("height") ?: 0,
                                isVideo = o.optString("type") == "VIDEO" ||
                                    mime.startsWith("video/")
                            )
                        )
                    }
                }
                pageToken = json.optString("nextPageToken").ifEmpty { null }
            } while (pageToken != null)
            items
        }

    /** Best-effort session cleanup after an import finishes. */
    suspend fun closePickSession(context: Context, sessionId: String) {
        withContext(Dispatchers.IO) {
            runCatching {
                executeAuthed(context) { token ->
                    Request.Builder().url("$PICKER_BASE/sessions/$sessionId")
                        .header("Authorization", "Bearer $token")
                        .delete()
                        .build()
                }.close()
            }
        }
    }

    /**
     * Downloads one picked item into MediaStore (Pictures/拉画相册/谷歌相册导入
     * or the Movies equivalent). Dedupe: an existing row with the same
     * display name and byte size short-circuits to that Uri. Tries
     * baseUrl+"=d" first (original bytes), then "=dv" for videos, then
     * the bare baseUrl.
     */
    suspend fun downloadPicked(context: Context, item: PickedItem): Result<Uri> =
        withContext(Dispatchers.IO) {
            val urls = mutableListOf(item.baseUrl + "=d")
            if (item.isVideo) urls.add(item.baseUrl + "=dv")
            urls.add(item.baseUrl)
            var lastError: Exception? = null
            for (url in urls) {
                try {
                    return@withContext downloadOne(context, item, url)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastError = e
                }
            }
            Result.failure(lastError ?: Exception("下载失败"))
        }

    private suspend fun downloadOne(context: Context, item: PickedItem, url: String): Result<Uri> {
        executeAuthed(context) { token ->
            Request.Builder().url(url).header("Authorization", "Bearer $token").build()
        }.use { resp ->
            if (!resp.isSuccessful) throw Exception("下载失败 ${resp.code}")
            val body = resp.body ?: throw Exception("下载返回空内容")
            val total = body.contentLength()
            val displayName = safeFileName(item)
            findExisting(context, item.isVideo, displayName, total)?.let {
                return Result.success(it)
            }
            val mime = item.mimeType.takeIf { it.contains("/") }
                ?: if (item.isVideo) "video/mp4" else "image/jpeg"
            val collection = if (item.isVideo) {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                if (Build.VERSION.SDK_INT >= 29) {
                    put(
                        MediaStore.MediaColumns.RELATIVE_PATH,
                        if (item.isVideo) IMPORT_VIDEO_PATH else IMPORT_IMAGE_PATH
                    )
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
            }
            val uri = context.contentResolver.insert(collection, values)
                ?: throw Exception("无法写入相册")
            try {
                var done = 0L
                val out = context.contentResolver.openOutputStream(uri)
                    ?: throw Exception("无法写入相册")
                out.use { o ->
                    body.byteStream().use { input ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val r = input.read(buf)
                            if (r < 0) break
                            o.write(buf, 0, r)
                            done += r
                        }
                    }
                }
                if (total > 0 && done != total) {
                    throw Exception("下载不完整（$done/$total 字节）")
                }
                if (Build.VERSION.SDK_INT >= 29) {
                    values.clear()
                    values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                    context.contentResolver.update(uri, values, null, null)
                }
                return Result.success(uri)
            } catch (e: Exception) {
                // Never leave a half-written pending row behind.
                runCatching { context.contentResolver.delete(uri, null, null) }
                throw e
            }
        }
    }

    private fun findExisting(
        context: Context,
        isVideo: Boolean,
        name: String,
        size: Long
    ): Uri? {
        if (size <= 0) return null
        val collection = if (isVideo) {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }
        return runCatching {
            context.contentResolver.query(
                collection,
                arrayOf(MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.SIZE}=?",
                arrayOf(name, size.toString()),
                null
            )?.use { c ->
                if (c.moveToFirst()) {
                    ContentUris.withAppendedId(collection, c.getLong(0))
                } else null
            }
        }.getOrNull()
    }

    private fun safeFileName(item: PickedItem): String {
        var name = item.filename.replace(Regex("[/\\\\]"), "_").trim()
        if (name.isEmpty()) name = "photos_${item.id}"
        if (!name.contains('.')) {
            val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(item.mimeType)
                ?: if (item.isVideo) "mp4" else "jpg"
            name = "$name.$ext"
        }
        return name
    }

    // ------------------------------------------------------------------
    // Backup upload (Photos Library API, append-only)
    // ------------------------------------------------------------------

    /**
     * The 「拉画相册备份」 album id, created on first use and cached in
     * prefs. Append-only scope cannot list albums, so the cache is the
     * only way back to the same album; if it is ever lost (disconnect
     * clears it), a fresh album with the same title is created.
     */
    suspend fun ensureAlbum(context: Context): Result<String> =
        withContext(Dispatchers.IO) {
            try {
                val cached = prefs(context).getString("photos_album_id", "") ?: ""
                if (cached.isNotEmpty()) return@withContext Result.success(cached)
                val payload = JSONObject().put(
                    "album", JSONObject().put("title", BACKUP_ALBUM_TITLE)
                )
                val json = postJson(context, "$LIBRARY_BASE/albums", payload)
                val id = json.optString("id")
                if (id.isEmpty()) throw Exception("谷歌相册没有返回相册编号")
                prefs(context).edit().putString("photos_album_id", id).apply()
                Result.success(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    private fun clearAlbumCache(context: Context) {
        prefs(context).edit().remove("photos_album_id").apply()
    }

    private class AlbumNotFoundException : Exception("备份相册不存在")

    /**
     * Uploads one local item into the backup album: raw-byte upload to
     * /v1/uploads, then mediaItems:batchCreate. If the cached album turns
     * out stale (deleted, or left over from another account), the cache
     * is cleared, a new album created, and the upload retried once.
     */
    suspend fun uploadMedia(
        context: Context,
        item: MediaItem,
        onProgress: (Float) -> Unit = {}
    ): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val mime = concreteMime(item)
                val albumId = ensureAlbum(context).getOrThrow()
                try {
                    val token = uploadBytes(context, item, mime, onProgress)
                    batchCreate(context, albumId, token, item.name)
                } catch (e: AlbumNotFoundException) {
                    clearAlbumCache(context)
                    val freshAlbum = ensureAlbum(context).getOrThrow()
                    val token = uploadBytes(context, item, mime, onProgress)
                    batchCreate(context, freshAlbum, token, item.name)
                }
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    private fun concreteMime(item: MediaItem): String {
        val mime = MediaOps.mimeOf(item)
        return if (mime.contains("/") && !mime.endsWith("/*")) mime
        else if (item.isVideo) "video/mp4" else "image/jpeg"
    }

    private fun openItemStream(context: Context, item: MediaItem): InputStream {
        val file = item.filePath?.let { File(it) }?.takeIf { it.exists() }
        if (file != null) return file.inputStream()
        return context.contentResolver.openInputStream(item.uri)
            ?: throw Exception("读不到这个文件：${item.name}")
    }

    /** POST /v1/uploads with raw protocol; returns the upload token. */
    private suspend fun uploadBytes(
        context: Context,
        item: MediaItem,
        mime: String,
        onProgress: (Float) -> Unit = {}
    ): String {
        val total = item.sizeBytes.coerceAtLeast(1)
        var sent = 0L
        val body = object : RequestBody() {
            override fun contentType() = "application/octet-stream".toMediaType()
            override fun contentLength(): Long =
                if (item.sizeBytes > 0) item.sizeBytes else -1
            override fun writeTo(sink: BufferedSink) {
                openItemStream(context, item).use { input ->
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
        executeAuthed(context) { token ->
            Request.Builder().url("$LIBRARY_BASE/uploads")
                .header("Authorization", "Bearer $token")
                .header("X-Goog-Upload-Protocol", "raw")
                .header("X-Goog-Upload-Content-Type", mime)
                .post(body)
                .build()
        }.use { resp ->
            val text = resp.body?.string()?.trim() ?: ""
            if (!resp.isSuccessful) {
                throw GoogleApiErrors.fromHttp("谷歌相册上传", resp.code, text)
            }
            if (text.isEmpty()) throw Exception("谷歌相册没有返回上传凭证")
            return text
        }
    }

    private suspend fun batchCreate(
        context: Context,
        albumId: String,
        uploadToken: String,
        fileName: String
    ) {
        val payload = JSONObject()
            .put("albumId", albumId)
            .put(
                "newMediaItems", JSONArray().put(
                    JSONObject()
                        .put("description", "")
                        .put(
                            "simpleMediaItem", JSONObject()
                                .put("uploadToken", uploadToken)
                                .put("fileName", fileName)
                        )
                )
            )
        executeAuthed(context) { token ->
            Request.Builder().url("$LIBRARY_BASE/mediaItems:batchCreate")
                .header("Authorization", "Bearer $token")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()
        }.use { resp ->
            val body = resp.body?.string() ?: "{}"
            if (resp.code == 404) throw AlbumNotFoundException()
            if (!resp.isSuccessful) {
                throw GoogleApiErrors.fromHttp("谷歌相册", resp.code, body)
            }
            val result = JSONObject(body).optJSONArray("newMediaItemResults")
                ?.optJSONObject(0)
            val status = result?.optJSONObject("status")
            val code = status?.optInt("code", 0) ?: 0
            if (code != 0) {
                // Per-item status carries a Google message too; route
                // it through the same friendly mapping (build-40).
                throw GoogleApiErrors.fromHttp(
                    "谷歌相册", 400,
                    JSONObject().put(
                        "error", JSONObject()
                            .put("message", status?.optString("message") ?: "")
                    ).toString()
                )
            }
            if (result?.optJSONObject("mediaItem") == null) {
                throw Exception("加入相册失败：${status?.optString("message") ?: "未知错误"}")
            }
        }
    }

    // ------------------------------------------------------------------
    // Uploaded-keys tracking (so backups never re-upload)
    // ------------------------------------------------------------------

    fun uploadedKeys(context: Context): Set<String> =
        prefs(context).getStringSet("photos_uploaded_keys", emptySet())?.toSet()
            ?: emptySet()

    fun markUploaded(context: Context, cacheKey: String) {
        val keys = uploadedKeys(context).toMutableSet()
        if (keys.add(cacheKey)) {
            prefs(context).edit().putStringSet("photos_uploaded_keys", keys).apply()
        }
    }
}

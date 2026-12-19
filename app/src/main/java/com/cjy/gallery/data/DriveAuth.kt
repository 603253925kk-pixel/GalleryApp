package com.cjy.gallery.data

import android.accounts.Account
import android.content.Context
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Google Drive OAuth via the Identity Authorization API.
 *
 * Scopes (also documented in Settings → 关于）:
 *  - drive.readonly: browse the user's existing Drive photos/videos.
 *  - drive.file: create and manage files this app uploads (the backup
 *    folder). The app never gets write access to the rest of the Drive.
 *
 * The Authorization API issues short-lived access tokens (~1h) and no
 * refresh token; when the user has already granted consent, re-calling
 * authorize() returns a fresh token silently, which is how expiry is
 * handled here.
 */
object DriveAuth {

    val SCOPES = listOf(
        Scope("https://www.googleapis.com/auth/drive.readonly"),
        Scope("https://www.googleapis.com/auth/drive.file")
    )

    private val REQUIRED_SCOPE_URIS = SCOPES.map { it.scopeUri }.toSet()

    // M22: single-flight refresh — concurrent callers (cloud page fires
    // several authorize() calls) share one in-flight refresh.
    private val refreshMutex = Mutex()

    /**
     * @param selectAccount true for the account-switch flow: sets
     * Prompt.SELECT_ACCOUNT so GMS always shows the account chooser
     * instead of silently reusing the previously granted account
     * (play-services-auth 21.5.0+). Normal connect/refresh keeps the
     * default prompt so silent re-authorize still works.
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
     * Turns an authorization failure into a user-readable explanation
     * plus the raw status code/message for diagnostics. Never returns a
     * bare "null" — silent/generic failures left the user stuck.
     */
    fun describeError(e: Throwable?): String {
        val api = e as? com.google.android.gms.common.api.ApiException
        val code = api?.statusCode
        val raw = e?.message?.takeIf { it.isNotBlank() } ?: e?.javaClass?.simpleName
        // CommonStatusCodes values (literals: some constants are not
        // present in every GMS version).
        val friendly = when (code) {
            10 -> "Google 后台未配置（缺少本应用的 OAuth 客户端），请联系开发者"
            7 -> "网络不通，请检查网络（需要能访问 Google 服务）后重试"
            16 -> "你取消了授权"
            1, 2, 3, 9, 17 ->
                "Google Play 服务不可用或版本太旧，请更新 Play 服务后重试"
            4 -> "需要先在手机上登录 Google 账号"
            15 -> "连接超时，请稍后重试"
            8 -> "Google 服务内部错误，请稍后重试"
            else -> "授权失败"
        }
        val detail = buildString {
            append(friendly)
            if (code != null) append("（错误码 $code）")
            if (!raw.isNullOrBlank() && raw != friendly) append("\n原始信息：$raw")
        }
        android.util.Log.e("DriveAuth", "authorize failed: $detail", e)
        return detail
    }

    /**
     * M22: verifies the granted scopes actually cover both Drive scopes.
     * Granular consent can grant only one, which otherwise surfaces as
     * permanent 403s with no re-authorize path. An empty granted list is
     * treated as "unknown" (some GMS paths omit it) and accepted.
     */
    fun hasRequiredScopes(result: AuthorizationResult): Boolean {
        val granted = result.grantedScopes.map { it.toString() }
        if (granted.isEmpty()) return true
        return granted.containsAll(REQUIRED_SCOPE_URIS)
    }

    /**
     * Tries to obtain a fresh access token without UI. Returns true when a
     * token was stored. Returns false when user interaction is required
     * (consent revoked / account changed) — the UI then prompts to
     * reconnect. Concurrent calls are single-flighted.
     */
    suspend fun refreshToken(context: Context): Boolean =
        refreshMutex.withLock { refreshTokenLocked(context) }

    private suspend fun refreshTokenLocked(context: Context): Boolean =
        suspendCancellableCoroutine { cont ->
            try {
                Identity.getAuthorizationClient(context)
                    .authorize(buildRequest())
                    .addOnSuccessListener { result ->
                        val token = result.accessToken
                        if (!result.hasResolution() && !token.isNullOrEmpty() &&
                            hasRequiredScopes(result)
                        ) {
                            // The Authorization API does not expose the
                            // token's remaining lifetime; GMS may return a
                            // cached token, so assume a conservative 55 min
                            // instead of the full hour (M22).
                            CloudStore.saveDriveToken(context, token, expiresInSec = 3300)
                            if (cont.isActive) cont.resume(true)
                        } else {
                            CloudStore.setDriveAuthExpired(context, true)
                            if (cont.isActive) cont.resume(false)
                        }
                    }
                    .addOnFailureListener {
                        CloudStore.setDriveAuthExpired(context, true)
                        if (cont.isActive) cont.resume(false)
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CloudStore.setDriveAuthExpired(context, true)
                if (cont.isActive) cont.resume(false)
            }
        }

    /** Refreshes when the stored token is missing or about to expire. */
    suspend fun ensureFreshToken(context: Context): Boolean {
        if (tokenLooksFresh(context)) return true
        return refreshMutex.withLock {
            // Double-check inside the lock: another caller may have
            // refreshed while we waited.
            if (tokenLooksFresh(context)) true else refreshTokenLocked(context)
        }
    }

    private fun tokenLooksFresh(context: Context): Boolean {
        val token = CloudStore.driveAccessToken(context)
        val expiry = CloudStore.driveTokenExpiryMs(context)
        return token.isNotEmpty() && expiry - System.currentTimeMillis() > 60_000
    }

    /**
     * Revokes the grant so the next authorize() shows the account
     * chooser instead of silently signing back into the same account.
     * Also clears the locally stored token and the expired flag
     * (via CloudStore.clearDriveToken).
     *
     * Mechanism (build-101): the official AuthorizationClient
     * revokeAccess (play-services-auth 21.4.0+) clears the GMS-side
     * saved-account association — the old endpoint-only revoke left
     * that association alive, so the consent screen kept pre-selecting
     * the old account. Layers, each best-effort:
     *  1. GMS revokeAccess for our scopes (account set when known).
     *  2. GMS clearToken for the cached access token.
     *  3. OAuth revoke endpoint fallback when the GMS call fails and
     *     a token is available.
     * The switch flow additionally authorizes with
     * Prompt.SELECT_ACCOUNT, so the chooser appears even if every
     * revoke layer fails.
     */
    suspend fun revokeAccess(context: Context): Boolean {
        val token = CloudStore.driveAccessToken(context)
        val email = CloudStore.driveAccountEmail(context)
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
            android.util.Log.w("DriveAuth", "GMS revokeAccess failed", e)
        }

        if (token.isNotEmpty()) {
            runCatching {
                client.clearToken(
                    ClearTokenRequest.builder().setToken(token).build()
                ).awaitResult()
            }
        }

        val endpointOk = if (!gmsOk && token.isNotEmpty()) {
            revokeViaEndpoint(token)
        } else {
            false
        }

        CloudStore.clearDriveToken(context)
        return gmsOk || endpointOk
    }

    /** Best-effort server-side grant revocation via the OAuth endpoint. */
    private suspend fun revokeViaEndpoint(token: String): Boolean =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val conn = java.net.URL("https://oauth2.googleapis.com/revoke")
                    .openConnection() as java.net.HttpURLConnection
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.connectTimeout = 10_000
                conn.readTimeout = 10_000
                val body = "token=" + java.net.URLEncoder.encode(token, "UTF-8")
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                conn.disconnect()
                code in 200..299
            }.getOrDefault(false)
        }
}

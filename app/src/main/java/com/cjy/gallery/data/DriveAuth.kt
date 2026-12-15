package com.cjy.gallery.data

import android.content.Context
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.resume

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

    fun buildRequest(): AuthorizationRequest =
        AuthorizationRequest.builder().setRequestedScopes(SCOPES).build()

    /**
     * M22: verifies the granted scopes actually cover both Drive scopes.
     * Granular consent can grant only one, which otherwise surfaces as
     * permanent 403s with no re-authorize path. An empty granted list is
     * treated as "unknown" (some GMS paths omit it) and accepted.
     */
    fun hasRequiredScopes(result: AuthorizationResult): Boolean {
        val granted = result.grantedScopes.map { it.scopeUri }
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
     * H17: revokes the GMS grant so the next authorize() shows the account
     * chooser instead of silently signing back into the same account.
     * Also clears the locally stored token.
     */
    suspend fun revokeAccess(context: Context): Boolean {
        val ok = suspendCancellableCoroutine { cont ->
            try {
                Identity.getAuthorizationClient(context)
                    .revokeAccess(
                        RevokeAccessRequest.builder().setScopes(SCOPES).build()
                    )
                    .addOnSuccessListener { if (cont.isActive) cont.resume(true) }
                    .addOnFailureListener { if (cont.isActive) cont.resume(false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (cont.isActive) cont.resume(false)
            }
        }
        CloudStore.clearDriveToken(context)
        return ok
    }
}

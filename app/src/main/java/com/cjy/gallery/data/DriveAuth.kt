package com.cjy.gallery.data

import android.content.Context
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.suspendCancellableCoroutine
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

    fun buildRequest(): AuthorizationRequest =
        AuthorizationRequest.builder().setRequestedScopes(SCOPES).build()

    /**
     * Tries to obtain a fresh access token without UI. Returns true when a
     * token was stored. Returns false when user interaction is required
     * (consent revoked / account changed) — the UI then prompts to
     * reconnect.
     */
    suspend fun refreshToken(context: Context): Boolean =
        suspendCancellableCoroutine { cont ->
            try {
                Identity.getAuthorizationClient(context)
                    .authorize(buildRequest())
                    .addOnSuccessListener { result ->
                        val token = result.accessToken
                        if (!result.hasResolution() && !token.isNullOrEmpty()) {
                            CloudStore.saveDriveToken(context, token)
                            if (cont.isActive) cont.resume(true)
                        } else {
                            if (cont.isActive) cont.resume(false)
                        }
                    }
                    .addOnFailureListener {
                        if (cont.isActive) cont.resume(false)
                    }
            } catch (e: Exception) {
                if (cont.isActive) cont.resume(false)
            }
        }

    /** Refreshes when the stored token is missing or about to expire. */
    suspend fun ensureFreshToken(context: Context): Boolean {
        val token = CloudStore.driveAccessToken(context)
        val expiry = CloudStore.driveTokenExpiryMs(context)
        if (token.isNotEmpty() && expiry - System.currentTimeMillis() > 60_000) {
            return true
        }
        return refreshToken(context)
    }
}

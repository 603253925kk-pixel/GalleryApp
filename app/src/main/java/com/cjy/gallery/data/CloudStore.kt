package com.cjy.gallery.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** Stores cloud credentials/tokens in EncryptedSharedPreferences. */
object CloudStore {

    // L21: cache the (expensive) EncryptedSharedPreferences instance instead
    // of rebuilding it on every read; keystore failures fall back to plain
    // prefs so a broken keystore cannot crash composition.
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
                    "cloud_secrets",
                    masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                )
            } catch (e: Exception) {
                // Keystore unavailable/corrupt: degrade to plain prefs rather
                // than crashing every cloud read.
                appContext.getSharedPreferences("cloud_secrets_fallback", Context.MODE_PRIVATE)
            }
            cachedPrefs = created
            return created
        }
    }

    // ---- Baidu ----
    fun baiduClientId(context: Context): String =
        prefs(context).getString("baidu_client_id", "") ?: ""

    fun baiduClientSecret(context: Context): String =
        prefs(context).getString("baidu_client_secret", "") ?: ""

    fun saveBaiduApp(context: Context, clientId: String, clientSecret: String) {
        prefs(context).edit()
            .putString("baidu_client_id", clientId.trim())
            .putString("baidu_client_secret", clientSecret.trim())
            .apply()
    }

    fun baiduAccessToken(context: Context): String =
        prefs(context).getString("baidu_access_token", "") ?: ""

    fun baiduRefreshToken(context: Context): String =
        prefs(context).getString("baidu_refresh_token", "") ?: ""

    fun baiduTokenExpiryMs(context: Context): Long =
        prefs(context).getLong("baidu_token_expiry", 0L)

    fun saveBaiduTokens(
        context: Context,
        accessToken: String,
        refreshToken: String,
        expiresInSec: Long
    ) {
        prefs(context).edit()
            .putString("baidu_access_token", accessToken)
            .putString("baidu_refresh_token", refreshToken)
            .putLong("baidu_token_expiry", System.currentTimeMillis() + expiresInSec * 1000)
            .apply()
    }

    fun clearBaiduTokens(context: Context) {
        prefs(context).edit()
            .remove("baidu_access_token")
            .remove("baidu_refresh_token")
            .remove("baidu_token_expiry")
            .apply()
    }

    fun baiduConnected(context: Context): Boolean = baiduAccessToken(context).isNotEmpty()

    // ---- Google Drive ----
    fun driveAccessToken(context: Context): String =
        prefs(context).getString("drive_access_token", "") ?: ""

    fun driveTokenExpiryMs(context: Context): Long =
        prefs(context).getLong("drive_token_expiry", 0L)

    fun saveDriveToken(context: Context, accessToken: String, expiresInSec: Long = 3600) {
        // M22: clamp to a sane range; callers pass the actual lifetime when
        // the token response provides one.
        val lifetimeSec = expiresInSec.coerceIn(60, 86_400)
        prefs(context).edit()
            .putString("drive_access_token", accessToken)
            .putLong("drive_token_expiry", System.currentTimeMillis() + lifetimeSec * 1000)
            .putBoolean("drive_auth_expired", false)
            .apply()
    }

    fun clearDriveToken(context: Context) {
        prefs(context).edit()
            .remove("drive_access_token")
            .remove("drive_token_expiry")
            .remove("drive_account_email")
            .remove("drive_account_name")
            .remove("drive_auth_expired")
            .apply()
    }

    fun driveConnected(context: Context): Boolean = driveAccessToken(context).isNotEmpty()

    /**
     * H17: true when a token exists but silent refresh failed (revoked /
     * consent withdrawn). The UI shows "登录已过期，点此重新连接" instead of
     * a dead "已连接" state.
     */
    fun driveAuthExpired(context: Context): Boolean =
        prefs(context).getBoolean("drive_auth_expired", false)

    fun setDriveAuthExpired(context: Context, expired: Boolean) {
        prefs(context).edit().putBoolean("drive_auth_expired", expired).apply()
    }

    fun saveDriveAccount(context: Context, email: String, name: String) {
        prefs(context).edit()
            .putString("drive_account_email", email)
            .putString("drive_account_name", name)
            .apply()
    }

    fun driveAccountEmail(context: Context): String =
        prefs(context).getString("drive_account_email", "") ?: ""

    fun driveAccountName(context: Context): String =
        prefs(context).getString("drive_account_name", "") ?: ""

    // ---- Drive backup preferences ----
    fun driveAutoBackup(context: Context): Boolean =
        prefs(context).getBoolean("drive_auto_backup", false)

    fun setDriveAutoBackup(context: Context, v: Boolean) {
        prefs(context).edit().putBoolean("drive_auto_backup", v).apply()
    }

    fun driveBackupWifiOnly(context: Context): Boolean =
        prefs(context).getBoolean("drive_backup_wifi_only", true)

    fun setDriveBackupWifiOnly(context: Context, v: Boolean) {
        prefs(context).edit().putBoolean("drive_backup_wifi_only", v).apply()
    }

    fun driveBackupChargingOnly(context: Context): Boolean =
        prefs(context).getBoolean("drive_backup_charging_only", false)

    fun setDriveBackupChargingOnly(context: Context, v: Boolean) {
        prefs(context).edit().putBoolean("drive_backup_charging_only", v).apply()
    }

    fun driveLastBackupMs(context: Context): Long =
        prefs(context).getLong("drive_last_backup_ms", 0L)

    fun setDriveLastBackupMs(context: Context, v: Long) {
        prefs(context).edit().putLong("drive_last_backup_ms", v).apply()
    }

    // ---- Resumable upload sessions (survive process death) ----
    fun saveUploadSession(context: Context, key: String, uri: String) {
        prefs(context).edit().putString("upload_session_$key", uri).apply()
    }

    fun uploadSession(context: Context, key: String): String =
        prefs(context).getString("upload_session_$key", "") ?: ""

    fun clearUploadSession(context: Context, key: String) {
        prefs(context).edit().remove("upload_session_$key").apply()
    }
}

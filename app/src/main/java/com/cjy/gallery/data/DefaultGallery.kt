package com.cjy.gallery.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import android.provider.Settings
import rikka.shizuku.Shizuku

/**
 * "替换三星相册" support: become the default gallery and optionally
 * disable Samsung Gallery via Shizuku's privileged shell. Everything
 * is reversible; 一键还原 restores the recorded prior state. No user
 * data is ever touched by these operations.
 */
object DefaultGallery {

    const val SAMSUNG_GALLERY = "com.sec.android.gallery3d"
    const val SHIZUKU_PKG = "moe.shizuku.privileged.api"
    const val PERMISSION_REQUEST_CODE = 1001

    private const val PREFS = "default_gallery"

    data class State(
        val samsungInstalled: Boolean,
        val samsungEnabled: Boolean,
        /** Package of the current preferred VIEW handler for images. */
        val preferredHandler: String?,
        val weArePreferred: Boolean,
        val shizukuInstalled: Boolean,
        val shizukuRunning: Boolean,
        val shizukuGranted: Boolean
    )

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun samsungEnabled(context: Context): Boolean? = try {
        val info = context.packageManager.getApplicationInfo(SAMSUNG_GALLERY, 0)
        info.enabled
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }

    fun preferredViewHandler(context: Context): String? {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*"
            )
        }
        val resolved = context.packageManager.resolveActivity(
            intent, PackageManager.MATCH_DEFAULT_ONLY
        )
        return resolved?.activityInfo?.packageName
    }

    fun shizukuInstalled(context: Context): Boolean = try {
        context.packageManager.getPackageInfo(SHIZUKU_PKG, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    fun shizukuRunning(): Boolean = runCatching { Shizuku.pingBinder() }
        .getOrDefault(false)

    fun shizukuGranted(): Boolean = runCatching {
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    fun state(context: Context): State {
        val samsung = samsungEnabled(context)
        val handler = preferredViewHandler(context)
        return State(
            samsungInstalled = samsung != null,
            samsungEnabled = samsung == true,
            preferredHandler = handler,
            weArePreferred = handler == context.packageName,
            shizukuInstalled = shizukuInstalled(context),
            shizukuRunning = shizukuRunning(),
            shizukuGranted = shizukuGranted()
        )
    }

    /**
     * Records the state before the first change so 一键还原 knows what
     * to restore. Only the first recording sticks (later changes are
     * ours, not the user's original setup).
     */
    fun recordPriorStateIfNeeded(context: Context) {
        val p = prefs(context)
        if (p.contains("prior_samsung_enabled")) return
        p.edit()
            .putBoolean("prior_samsung_enabled", samsungEnabled(context) != false)
            .putString("prior_handler", preferredViewHandler(context) ?: "")
            .putLong("recorded_at", System.currentTimeMillis())
            .apply()
    }

    fun priorSamsungEnabled(context: Context): Boolean =
        prefs(context).getBoolean("prior_samsung_enabled", true)

    fun requestShizukuPermission() {
        runCatching { Shizuku.requestPermission(PERMISSION_REQUEST_CODE) }
    }

    data class ShellResult(val exitCode: Int, val output: String)

    fun runShell(command: String): ShellResult {
        return runCatching {
            // Shizuku.newProcess is private in API 13.x; call it via
            // reflection (the documented workaround used by Shizuku apps).
            val method = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            ).apply { isAccessible = true }
            val process = method.invoke(
                null, arrayOf("sh", "-c", command), null, null
            ) as Process
            val out = process.inputStream.bufferedReader().readText()
            val err = process.errorStream.bufferedReader().readText()
            val code = process.waitFor()
            ShellResult(code, (out + err).trim())
        }.getOrElse { ShellResult(-1, it.message ?: "shell failed") }
    }

    fun disableSamsung(context: Context): ShellResult {
        recordPriorStateIfNeeded(context)
        return runShell("pm disable-user --user 0 $SAMSUNG_GALLERY")
    }

    fun enableSamsung(): ShellResult =
        runShell("pm enable $SAMSUNG_GALLERY")

    /**
     * Clears our preferred-activity defaults so the system chooser
     * returns. Tries the shell first; the UI falls back to deep links
     * when the shell route is unavailable.
     */
    fun clearOurDefaults(context: Context): ShellResult =
        runShell("cmd package clear-preferred-activities ${context.packageName}")

    /** Intent that triggers the system "open with" chooser for images. */
    fun viewChooserIntent(context: Context): Intent? {
        val uri = runCatching {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Images.Media._ID),
                null, null,
                "${MediaStore.Images.Media.DATE_ADDED} DESC"
            )?.use { c ->
                if (c.moveToFirst()) {
                    android.content.ContentUris.withAppendedId(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(0)
                    )
                } else null
            }
        }.getOrNull() ?: return null
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "image/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun samsungAppInfoIntent(): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:$SAMSUNG_GALLERY")
        }

    fun ourAppInfoIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
        }

    fun defaultAppsIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)

    fun shizukuPlayIntent(): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$SHIZUKU_PKG"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun shizukuGithubIntent(): Intent =
        Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://github.com/RikkaApps/Shizuku/releases")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

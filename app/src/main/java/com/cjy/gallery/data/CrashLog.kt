package com.cjy.gallery.data

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * In-app crash reporter: installs an uncaught-exception handler that
 * appends the stack trace (with device/app context) to
 * filesDir/crash/crash-log.txt before delegating to the previous
 * handler. Settings → 导出崩溃日志 shares or copies the file so a
 * crash on the user's phone is diagnosable without adb.
 */
object CrashLog {

    private const val MAX_BYTES = 256 * 1024

    fun install(context: Context) {
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { append(appContext, thread, error) }
            previous?.uncaughtException(thread, error)
        }
    }

    fun file(context: Context): File =
        File(File(context.filesDir, "crash").apply { mkdirs() }, "crash-log.txt")

    fun hasLog(context: Context): Boolean =
        runCatching { file(context).let { it.exists() && it.length() > 0 } }
            .getOrDefault(false)

    fun read(context: Context): String =
        runCatching { file(context).readText() }.getOrDefault("")

    fun clear(context: Context) {
        runCatching { file(context).delete() }
    }

    /** Share the crash log via the system chooser (FileProvider). */
    fun share(context: Context) {
        val f = file(context)
        if (!f.exists()) return
        val uri = FileProvider.getUriForFile(
            context, "${context.packageName}.fileprovider", f
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "拉画相册崩溃日志")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "导出崩溃日志"))
    }

    private fun append(context: Context, thread: Thread, error: Throwable) {
        val f = file(context)
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
            .format(Date())
        val sw = StringWriter()
        error.printStackTrace(PrintWriter(sw))
        val version = runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            "${info.versionName} (${info.longVersionCode})"
        }.getOrDefault("?")
        val entry = buildString {
            append("===== $stamp =====\n")
            append("app: 拉画相册 $version\n")
            append("device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE})\n")
            append("thread: ${thread.name}\n")
            append(sw.toString())
            append("\n")
        }
        // Keep the tail: newest crashes matter most.
        val existing = if (f.exists()) f.readText() else ""
        val combined = existing + entry
        f.writeText(
            if (combined.length > MAX_BYTES) combined.takeLast(MAX_BYTES) else combined
        )
    }
}

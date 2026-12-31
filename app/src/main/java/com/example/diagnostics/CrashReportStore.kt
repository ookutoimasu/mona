package com.example.diagnostics

import android.content.Context
import android.os.Build
import com.example.update.APP_VERSION_NAME
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Persists the most recent uncaught exception stack trace into `filesDir/last_crash.txt`
 * so users can copy or clear diagnostics from Settings -> About & Updates without ADB.
 */
object CrashReportStore {
    const val CRASH_FILE_NAME = "last_crash.txt"
    private const val MAX_REPORT_CHARS = 32_768

    @Volatile
    private var installed = false

    fun crashFile(context: Context): File = File(context.applicationContext.filesDir, CRASH_FILE_NAME)

    fun installDefaultHandler(context: Context) {
        if (installed) return
        synchronized(this) {
            if (installed) return
            val appContext = context.applicationContext
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                runCatching {
                    val report = formatCrashReport(
                        throwable = throwable,
                        threadName = thread.name,
                        appVersion = APP_VERSION_NAME,
                        deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
                        sdkInt = Build.VERSION.SDK_INT,
                        timestampMs = System.currentTimeMillis(),
                    )
                    writeReport(appContext, report)
                }
                previous?.uncaughtException(thread, throwable)
            }
            installed = true
        }
    }

    fun formatCrashReport(
        throwable: Throwable,
        threadName: String,
        appVersion: String = APP_VERSION_NAME,
        deviceModel: String = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
        sdkInt: Int = Build.VERSION.SDK_INT,
        timestampMs: Long = System.currentTimeMillis(),
    ): String {
        val formatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val formattedTime = formatter.format(Date(timestampMs))
        val header = buildString {
            appendLine("Mona Crash Report")
            appendLine("Time (UTC): $formattedTime")
            appendLine("Version: $appVersion")
            appendLine("Device: ${deviceModel.ifBlank { "Unknown" }} (Android SDK $sdkInt)")
            appendLine("Thread: ${threadName.ifBlank { "unknown" }}")
            appendLine("---")
        }
        val stack = throwable.stackTraceToString()
        val combined = header + stack
        return if (combined.length > MAX_REPORT_CHARS) {
            combined.take(MAX_REPORT_CHARS) + "\n... [truncated]"
        } else {
            combined
        }
    }

    fun writeReport(context: Context, content: String) {
        val target = crashFile(context)
        target.parentFile?.mkdirs()
        target.writeText(content, Charsets.UTF_8)
    }

    fun readReport(context: Context): String? {
        val file = crashFile(context)
        if (!file.exists() || file.length() <= 0L) return null
        return runCatching { file.readText(Charsets.UTF_8) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
    }

    fun clearReport(context: Context): Boolean {
        val file = crashFile(context)
        return if (file.exists()) {
            runCatching { file.delete() }.getOrDefault(false)
        } else {
            true
        }
    }
}

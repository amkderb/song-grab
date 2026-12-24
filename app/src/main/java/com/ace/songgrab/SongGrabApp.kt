package com.ace.songgrab

import android.app.Application
import android.content.Context
import android.os.Build
import org.schabi.newpipe.extractor.NewPipe
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Application class: sets up NewPipe, stores the app context for the add-on
 * sources, and installs a crash handler that writes the stack trace to
 * filesDir/crash.txt. MainActivity reads that file on the next start and shows
 * the crash screen (Copy / Share / Continue).
 */
class CrashApp : Application() {
    override fun onCreate() {
        super.onCreate()
        ensureNewPipe()
        LyricsCache.bind(applicationContext)
        addonContext = applicationContext
        addonPrefs = applicationContext.getSharedPreferences("songgrab", Context.MODE_PRIVATE)
        installCrashHandler(applicationContext)
    }
}

fun ensureNewPipe() {
    if (NewPipe.getDownloader() == null) {
        NewPipe.init(NetDownloader())
    }
}

private fun installCrashHandler(context: Context) {
    val previous = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, error ->
        try {
            File(context.filesDir, CRASH_FILE).writeText(buildCrashText(error))
        } catch (_: Throwable) {
        }
        if (previous != null) {
            previous.uncaughtException(thread, error)
        } else {
            android.os.Process.killProcess(android.os.Process.myPid())
        }
    }
}

const val CRASH_FILE = "crash.txt"

fun buildCrashText(error: Throwable): String {
    val whenText = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
    val sw = StringWriter()
    error.printStackTrace(PrintWriter(sw))
    return buildString {
        appendLine("Sonar crash report")
        appendLine("Time: $whenText")
        appendLine("App: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) sha ${BuildConfig.GIT_SHA}")
        appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
        appendLine()
        append(sw.toString())
    }
}

fun readCrash(context: Context): String? {
    return try {
        val f = File(context.filesDir, CRASH_FILE)
        if (f.exists() && f.length() > 0) f.readText() else null
    } catch (_: Exception) {
        null
    }
}

fun clearCrash(context: Context) {
    try {
        File(context.filesDir, CRASH_FILE).delete()
    } catch (_: Exception) {
    }
}

fun recordLastError(context: Context, message: String) {
    try {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
        context.getSharedPreferences("songgrab", Context.MODE_PRIVATE)
            .edit()
            .putString("last_error", "$stamp  $message")
            .apply()
    } catch (_: Exception) {
    }
}

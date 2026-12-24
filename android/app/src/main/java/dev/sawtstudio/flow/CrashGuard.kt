package dev.sawtstudio.flow

import android.content.Context
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Lightweight on-device crash & error log so no silent failure ever leaves the user guessing.
 */
object CrashGuard {
    private const val TAG = "SawtFlow"
    private const val FILE_NAME = "last_error.txt"

    @Volatile
    private var installed = false

    fun install(context: Context) {
        if (installed) return
        installed = true
        val appCtx = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            record(appCtx, "Uncaught on ${thread.name}", throwable)
            previous?.uncaughtException(thread, throwable)
        }
    }

    fun record(context: Context, where: String, throwable: Throwable) {
        Log.e(TAG, where, throwable)
        try {
            val sw = StringWriter()
            throwable.printStackTrace(PrintWriter(sw))
            val stamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
            val summary = "[$stamp] $where: ${throwable.javaClass.simpleName}: ${throwable.message}\n" +
                sw.toString().lines().take(8).joinToString("\n")
            File(context.applicationContext.filesDir, FILE_NAME).writeText(summary)
        } catch (_: Throwable) {}
    }

    fun readLastError(context: Context): String? {
        return try {
            val f = File(context.applicationContext.filesDir, FILE_NAME)
            if (f.isFile) f.readText().takeIf { it.isNotBlank() } else null
        } catch (_: Throwable) {
            null
        }
    }

    fun clear(context: Context) {
        try {
            File(context.applicationContext.filesDir, FILE_NAME).delete()
        } catch (_: Throwable) {}
    }
}

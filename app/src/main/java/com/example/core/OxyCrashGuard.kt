package com.example.core

import android.content.Context
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val TAG = "OxyCrashGuard"
private const val CRASH_FILE_NAME = "oxy_last_crash.txt"

object OxyCrashGuard {
    @Volatile
    private var installed = false

    fun install(context: Context) {
        if (installed) return
        installed = true
        val appContext = context.applicationContext
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                val report = buildString {
                    appendLine("Time: $timestamp")
                    appendLine("Thread: ${thread.name}")
                    appendLine("Message: ${throwable.message}")
                    appendLine(sw.toString().take(8000))
                }
                File(appContext.filesDir, CRASH_FILE_NAME).writeText(report)
                Log.e(TAG, "Captured uncaught exception in OXY 4.1", throwable)
            }
            previousHandler?.uncaughtException(thread, throwable)
        }
    }

    fun readLastCrash(context: Context): String? {
        val file = File(context.applicationContext.filesDir, CRASH_FILE_NAME)
        return if (file.exists()) runCatching { file.readText() }.getOrNull() else null
    }

    fun clearLastCrash(context: Context) {
        val file = File(context.applicationContext.filesDir, CRASH_FILE_NAME)
        if (file.exists()) runCatching { file.delete() }
    }
}

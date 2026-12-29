package dev.mish.player

import android.content.Context
import java.io.File
import java.util.Date

/** Saves the last crash so the app can show it on the next launch. */
object CrashLog {
    private fun file(context: Context) = File(context.filesDir, "crash-log.txt")

    fun install(context: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        if (previous is CrashHandler) return
        Thread.setDefaultUncaughtExceptionHandler(CrashHandler(context.applicationContext ?: context, previous))
    }

    fun record(context: Context, error: Throwable, threadName: String = Thread.currentThread().name) {
        runCatching {
            val text = buildString {
                appendLine("time: ${Date()}")
                appendLine("version: ${BuildConfig.VERSION_NAME}")
                appendLine("thread: $threadName")
                appendLine(error.stackTraceToString().take(6000))
            }
            file(context).writeText(text)
        }
    }

    private class CrashHandler(private val context: Context, private val previous: Thread.UncaughtExceptionHandler?) :
        Thread.UncaughtExceptionHandler {
        override fun uncaughtException(thread: Thread, error: Throwable) {
            record(context, error, thread.name)
            previous?.uncaughtException(thread, error)
        }
    }

    fun read(context: Context): String? =
        runCatching { file(context).takeIf { it.exists() && it.length() > 0 }?.readText() }.getOrNull()

    fun clear(context: Context) {
        runCatching { file(context).delete() }
    }

    fun firstLine(context: Context): String? {
        val text = read(context) ?: return null
        val lines = text.lines().filter { it.isNotBlank() }
        return lines.firstOrNull { it.contains("Exception") || it.contains("Error") } ?: lines.getOrNull(3)
    }
}

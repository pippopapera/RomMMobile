package com.rommmobile.app.core.util

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Rotating on-disk log (2 files x 1 MB) exportable from the diagnostics screen. Without it,
 * diagnosing a problem on a Chinese handheld over chat is guesswork.
 */
@Singleton
class FileLogger @Inject constructor(@ApplicationContext private val context: Context) {

    private val dir: File get() = File(context.filesDir, "logs").apply { mkdirs() }
    private val current: File get() = File(dir, "app.log")
    private val previous: File get() = File(dir, "app.log.1")
    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "file-logger").apply { isDaemon = true } }
    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)

    fun install() {
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                write("E", "CRASH", "Uncaught on ${t.name}: ${Log.getStackTraceString(e)}")
                executor.shutdown()
                executor.awaitTermination(500, java.util.concurrent.TimeUnit.MILLISECONDS)
            } catch (_: Throwable) {
            }
            previousHandler?.uncaughtException(t, e)
        }
        i("App", "process start")
    }

    fun i(tag: String, msg: String) { Log.i(tag, msg); write("I", tag, msg) }
    fun w(tag: String, msg: String, tr: Throwable? = null) { Log.w(tag, msg, tr); write("W", tag, msg + (tr?.let { "\n" + Log.getStackTraceString(it) } ?: "")) }
    fun e(tag: String, msg: String, tr: Throwable? = null) { Log.e(tag, msg, tr); write("E", tag, msg + (tr?.let { "\n" + Log.getStackTraceString(it) } ?: "")) }

    private fun write(level: String, tag: String, msg: String) {
        val at = Date()
        executor.execute {
            try {
                // SimpleDateFormat is mutable. Confine it to the single writer thread.
                val line = "${fmt.format(at)} $level/$tag: $msg\n"
                synchronized(filesLock) {
                    val f = current
                    if (f.length() > MAX_BYTES) {
                        previous.delete()
                        f.renameTo(previous)
                    }
                    f.appendText(line)
                }
            } catch (_: Throwable) {
            }
        }
    }

    // Rotations, exports and reads run off Main and must see a consistent pair of files.
    private val filesLock = Any()

    /** Merges both rotation files into one export in the cache dir. */
    fun export(): File = synchronized(filesLock) {
        val out = File(context.cacheDir, "rommmobile-log.txt")
        out.outputStream().use { os ->
            if (previous.exists()) previous.inputStream().use { it.copyTo(os) }
            if (current.exists()) current.inputStream().use { it.copyTo(os) }
        }
        out
    }

    fun tail(lines: Int): List<String> = synchronized(filesLock) { logTail(previous, current, lines) }

    private companion object { const val MAX_BYTES = 1L * 1024 * 1024 }
}

/** Read the newer rotation first. Retain at most the requested number of lines per file. */
internal fun logTail(previous: File, current: File, lines: Int): List<String> {
    if (lines <= 0) return emptyList()
    fun last(file: File, count: Int): List<String> {
        if (!file.exists()) return emptyList()
        val out = ArrayDeque<String>()
        file.forEachLine { line ->
            if (out.size == count) out.removeFirst()
            out.addLast(line)
        }
        return out
    }
    val recent = last(current, lines)
    if (recent.size == lines) return recent
    return last(previous, lines - recent.size) + recent
}

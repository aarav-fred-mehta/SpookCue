package dev.spookcue.util

import android.content.Context
import android.util.Log
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Diagnostic file & logcat logger compiled only when `-PshowDebugMenu=true` is passed.
 * Uses a persistent BufferedWriter and reusable Date/formatter to minimize allocation overhead.
 */
object AppLogger {

    private const val MAX_LOG_SIZE_BYTES = 2 * 1024 * 1024L // 2 MB
    private var logDir: File? = null
    private var logFile: File? = null
    private var writer: BufferedWriter? = null
    private var approxBytesWritten = 0L
    private val dateFormat = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    private val reusableDate = Date()
    private val lock = Any()

    fun init(context: Context) {
        synchronized(lock) {
            closeWriterLocked()
            val dir = File(context.filesDir, "logs")
            if (!dir.exists()) dir.mkdirs()
            logDir = dir
            logFile = File(dir, "spookcue.log")
            rotateIfNeededLocked()
            openWriterLocked()
            writeLocked("I", "AppLogger", "=== SpookCue Diagnostic Log Session Started ===")
        }
    }

    fun d(tag: String, msg: String) {
        Log.d(tag, msg)
        writeToFile("D", tag, msg)
    }

    fun i(tag: String, msg: String) {
        Log.i(tag, msg)
        writeToFile("I", tag, msg)
    }

    fun w(tag: String, msg: String, tr: Throwable? = null) {
        Log.w(tag, msg, tr)
        val fullMsg = if (tr != null) "$msg\n${Log.getStackTraceString(tr)}" else msg
        writeToFile("W", tag, fullMsg)
    }

    fun e(tag: String, msg: String, tr: Throwable? = null) {
        Log.e(tag, msg, tr)
        val fullMsg = if (tr != null) "$msg\n${Log.getStackTraceString(tr)}" else msg
        writeToFile("E", tag, fullMsg)
    }

    private fun writeToFile(level: String, tag: String, message: String) {
        synchronized(lock) {
            writeLocked(level, tag, message)
        }
    }

    private fun writeLocked(level: String, tag: String, message: String) {
        val target = writer ?: return
        try {
            if (approxBytesWritten > MAX_LOG_SIZE_BYTES) {
                closeWriterLocked()
                rotateIfNeededLocked()
                openWriterLocked()
            }
            val activeWriter = writer ?: return
            reusableDate.time = System.currentTimeMillis()
            val line = "${dateFormat.format(reusableDate)} $level/$tag: $message\n"
            activeWriter.write(line)
            activeWriter.flush()
            approxBytesWritten += line.length
        } catch (_: Exception) {
            closeWriterLocked()
        }
    }

    private fun openWriterLocked() {
        val file = logFile ?: return
        try {
            approxBytesWritten = if (file.exists()) file.length() else 0L
            writer = BufferedWriter(FileWriter(file, true), 8192)
        } catch (_: Exception) {
            writer = null
        }
    }

    private fun rotateIfNeededLocked() {
        val dir = logDir ?: return
        val file = logFile ?: return
        if (file.exists() && file.length() > MAX_LOG_SIZE_BYTES) {
            val oldFile = File(dir, "spookcue.log.old")
            if (oldFile.exists()) oldFile.delete()
            file.renameTo(oldFile)
            logFile = File(dir, "spookcue.log")
            approxBytesWritten = 0L
        }
    }

    private fun closeWriterLocked() {
        try {
            writer?.close()
        } catch (_: Exception) {
        }
        writer = null
    }
}

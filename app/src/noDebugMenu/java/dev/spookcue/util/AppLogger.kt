package dev.spookcue.util

import android.content.Context

/**
 * Zero-cost no-op logger used when `-PshowDebugMenu=true` is not passed at compile time.
 * Avoids disk I/O, log files, timestamp formatting, and hot-loop overhead.
 */
@Suppress("UNUSED_PARAMETER")
object AppLogger {
    fun init(context: Context) = Unit
    fun d(tag: String, msg: String) = Unit
    fun i(tag: String, msg: String) = Unit
    fun w(tag: String, msg: String, tr: Throwable? = null) = Unit
    fun e(tag: String, msg: String, tr: Throwable? = null) = Unit
}

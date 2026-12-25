package com.riyadm.BattNavo.monitor

import android.util.Log as AndroidLog
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Small in-memory log. It only leaves the phone when the user shares a diagnostics report. */
object Log {
    @Volatile var verbose = false
    private const val TAG = "BattNavo"
    private const val MAX = 400
    private val lines = ArrayDeque<String>()
    private val stamp = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")

    fun d(msg: String) {
        if (!verbose) return
        AndroidLog.d(TAG, msg)
        add("D $msg")
    }

    fun i(msg: String) {
        AndroidLog.i(TAG, msg)
        add("I $msg")
    }

    fun w(msg: String, e: Throwable? = null) {
        AndroidLog.w(TAG, msg, e)
        add("W $msg" + (e?.let { ": ${it.javaClass.simpleName} ${it.message}" } ?: ""))
    }

    @Synchronized private fun add(s: String) {
        lines.addLast("${LocalDateTime.now().format(stamp)} $s")
        while (lines.size > MAX) lines.removeFirst()
    }

    @Synchronized fun dump(): String = lines.joinToString("\n")
}

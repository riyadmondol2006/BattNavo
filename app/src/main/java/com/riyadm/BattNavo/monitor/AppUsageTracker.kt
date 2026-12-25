package com.riyadm.BattNavo.monitor

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.Process

/** Splits screen-on time between foreground apps. */
class AppUsageTracker(private val context: Context) {
    private val usm = context.getSystemService(UsageStatsManager::class.java)
    private var foreground: String? = null
    private var cursor = 0L
    private var stale = true

    fun allowed(): Boolean = hasAccess(context)

    /** Foreground time per package between the previous call and [now]. */
    fun drain(now: Long): Map<String, Long> {
        val from = cursor
        cursor = now
        // After a pause, look back far enough to learn which app is open by now. Only time after
        // [from] is credited.
        val replay = stale || from == 0L
        stale = false
        val begin = if (replay) now - 60 * 60_000L else from
        val events = runCatching { usm.queryEvents(begin, now) }.getOrNull() ?: return emptyMap()
        val out = HashMap<String, Long>()
        var mark = if (from == 0L) now else from
        val e = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            when (e.eventType) {
                RESUMED -> {
                    credit(out, mark, e.timeStamp)
                    mark = maxOf(mark, e.timeStamp)
                    foreground = e.packageName
                }
                PAUSED -> if (e.packageName == foreground) {
                    credit(out, mark, e.timeStamp)
                    mark = maxOf(mark, e.timeStamp)
                    foreground = null
                }
                UsageEvents.Event.SCREEN_NON_INTERACTIVE -> {
                    credit(out, mark, e.timeStamp)
                    mark = maxOf(mark, e.timeStamp)
                }
            }
        }
        credit(out, mark, now)
        return out
    }

    private fun credit(out: HashMap<String, Long>, from: Long, to: Long) {
        val pkg = foreground ?: return
        if (to > from) out[pkg] = (out[pkg] ?: 0) + (to - from)
    }

    fun skipTo(now: Long) {
        cursor = now
        foreground = null
        stale = true
    }

    companion object {
        private const val RESUMED = 1
        private const val PAUSED = 2

        fun hasAccess(context: Context): Boolean {
            val ops = context.getSystemService(AppOpsManager::class.java)
            val mode = if (Build.VERSION.SDK_INT >= 29) {
                ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
            } else {
                @Suppress("DEPRECATION")
                ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
            }
            return mode == AppOpsManager.MODE_ALLOWED ||
                mode == AppOpsManager.MODE_DEFAULT &&
                context.checkSelfPermission(android.Manifest.permission.PACKAGE_USAGE_STATS) == android.content.pm.PackageManager.PERMISSION_GRANTED
        }
    }
}

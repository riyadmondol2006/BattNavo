package com.riyadm.BattNavo.core

import androidx.room.Entity
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

@Serializable
data class OsUpdate(val time: Long, val from: String, val to: String)

/** One run of the quick charger test. */
@Serializable
@Entity(tableName = "charger_tests")
data class ChargerTest(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val time: Long,
    val name: String,
    val avgW: Double,
    val peakW: Double,
    val avgMa: Double,
    val level: Int,
    val tempC: Float,
)

/** Totals since the battery was last filled up. Short top-ups in between do not reset them. */
data class SinceFull(val start: Long, val level: Int, val elapsedMs: Long, val screenMs: Long, val usedPct: Double, val addedPct: Double)

data class Rates(val onPctH: Double?, val offPctH: Double?, val screenPerFullMs: Long?)

data class Comparison(val update: OsUpdate, val before: Rates, val after: Rates)

enum class ChargeClass { SLOW, NORMAL, FAST, RAPID }

enum class Verdict { LIKE_NEW, GOOD, WORN, REPLACE }

object Insights {
    private const val WEEK = 7 * 86_400_000L

    /** [goal] is what the user treats as full, so people who stop at 80 % get useful totals as well. */
    fun sinceFull(sessions: List<Session>, goal: Int, now: Long): SinceFull? {
        val base = sessions.filter { it.charging && !it.open && it.levelDelta > 0 && (it.fullTime != null || it.endLevel >= goal) }
            .maxByOrNull { it.endTime } ?: return null
        val after = sessions.filter { it.startTime >= base.startTime && it.id != base.id }
        return SinceFull(
            start = base.endTime,
            level = base.endLevel,
            elapsedMs = (now - base.endTime).coerceAtLeast(0),
            screenMs = after.filter { !it.charging }.sumOf { it.onMs },
            usedPct = after.filter { !it.charging }.sumOf { it.levelDelta.coerceAtLeast(0) }.toDouble(),
            addedPct = after.filter { it.charging }.sumOf { it.levelDelta.coerceAtLeast(0) }.toDouble(),
        )
    }

    /** Measured rates without any assumed values. Null where there is too little data to say anything. */
    fun rates(sessions: List<Session>): Rates {
        val d = sessions.filter { !it.charging }
        val onH = d.sumOf { it.onMs } / 3_600_000.0
        val offH = d.sumOf { it.offMs } / 3_600_000.0
        val used = d.sumOf { it.onPct + it.offPct }
        return Rates(
            onPctH = if (onH >= 2) d.sumOf { it.onPct } / onH else null,
            offPctH = if (offH >= 6) d.sumOf { it.offPct } / offH else null,
            screenPerFullMs = if (used >= 50 && onH >= 1) (d.sumOf { it.onMs } * 100.0 / used).toLong() else null,
        )
    }

    /** The week before the newest system update against the week after it. */
    fun compare(sessions: List<Session>, updates: List<OsUpdate>, now: Long): Comparison? {
        val u = updates.maxByOrNull { it.time } ?: return null
        if (now - u.time > 30 * 86_400_000L) return null
        val before = rates(sessions.filter { it.startTime >= u.time - WEEK && it.endTime <= u.time })
        val after = rates(sessions.filter { it.startTime >= u.time && it.startTime < u.time + WEEK })
        val useful = before.onPctH != null && after.onPctH != null || before.offPctH != null && after.offPctH != null
        return if (useful) Comparison(u, before, after) else null
    }

    /** Rough classes for the power that reaches the battery, which is a little less than the charger delivers. */
    fun classify(watts: Double): ChargeClass = when {
        watts < 6 -> ChargeClass.SLOW
        watts < 13 -> ChargeClass.NORMAL
        watts < 26 -> ChargeClass.FAST
        else -> ChargeClass.RAPID
    }

    fun verdict(percent: Double): Verdict = when {
        percent >= 92 -> Verdict.LIKE_NEW
        percent >= 80 -> Verdict.GOOD
        percent >= 65 -> Verdict.WORN
        else -> Verdict.REPLACE
    }
}

enum class PlugCommand { OFF, ON }

/** When to switch a smart plug. The phone's own charging state is the feedback: no reaction means try again. */
object PlugRules {
    private const val RETRY_OFF = 3 * 60_000L
    private const val RETRY_ON = 15 * 60_000L

    /** Below the target by a margin, or the plug would switch back and forth. */
    fun lowLimit(target: Int, low: Int) = minOf(low, target - 10)

    fun decide(now: Snapshot, target: Int, low: Int, lastOff: Long, lastOn: Long, skip: Boolean = false): PlugCommand? {
        fun due(last: Long, wait: Long) = last == 0L || now.elapsedMs < last || now.elapsedMs - last >= wait
        return when {
            now.charging && !skip && now.level >= target && due(lastOff, RETRY_OFF) -> PlugCommand.OFF
            !now.charging && now.level <= lowLimit(target, low) && due(lastOn, RETRY_ON) -> PlugCommand.ON
            else -> null
        }
    }
}

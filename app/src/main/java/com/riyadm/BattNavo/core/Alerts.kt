package com.riyadm.BattNavo.core

import kotlinx.serialization.Serializable

enum class Alert { TARGET, FULL, HOT, LOW, DRAIN, COLD }

data class AlertConfig(
    val targetOn: Boolean = true,
    val target: Int = 80,
    /** Minutes between reminders while the charger stays connected; 0 means remind once. */
    val repeatMin: Int = 0,
    val fullOn: Boolean = false,
    val hotOn: Boolean = true,
    val hotC: Int = 43,
    val lowOn: Boolean = false,
    val low: Int = 20,
    val drainOn: Boolean = true,
    val coldOn: Boolean = false,
    val coldC: Int = 5,
)

/** What has fired already. Stored, so a restarted process does not repeat an alert. */
@Serializable
data class AlertState(
    val targetFor: Int = -1,
    val targetAt: Long = 0,
    val skipTarget: Boolean = false,
    /** The skip has covered a charge already. One that was asked for on battery waits for the next charge. */
    val skipUsed: Boolean = false,
    val full: Boolean = false,
    val hot: Boolean = false,
    val low: Boolean = false,
    val cold: Boolean = false,
    val drainAt: Long = 0,
    /** Elapsed time at which the user wants to be reminded again; 0 when nothing is snoozed. */
    val snoozeUntil: Long = 0,
    /** Elapsed time of the unplug, or -1 while on the charger. */
    val unpluggedAt: Long = -1,
)

/** Decides when to alert. Each alert fires once and re-arms only after the condition has cleared. */
class AlertEngine(state: AlertState = AlertState()) {
    var state = state
        private set

    /** Ignore the target alarm until the charger is unplugged. */
    fun skipThisCharge() { state = state.copy(skipTarget = true, skipUsed = false, snoozeUntil = 0) }

    fun snooze(now: Long, minutes: Int) { state = state.copy(snoozeUntil = now + minutes * 60_000L) }

    /** Alerts whose cause has gone away since the last call, so their notifications can go too. */
    var resolved: Set<Alert> = emptySet()
        private set

    /** Elapsed times mean nothing after a reboot. */
    fun restore(saved: AlertState, sameBoot: Boolean) {
        state = if (sameBoot) saved else saved.copy(targetAt = 0, drainAt = 0, snoozeUntil = 0, unpluggedAt = if (saved.unpluggedAt >= 0) 0 else -1)
    }

    fun evaluate(now: Snapshot, reallyFull: Boolean, idlePctPerHour: Double?, usualIdlePctPerHour: Double, c: AlertConfig): List<Alert> {
        val out = mutableListOf<Alert>()
        var s = state
        val t = now.elapsedMs
        if (now.charging) {
            s = s.copy(low = false, unpluggedAt = -1, skipUsed = s.skipTarget)
            // Phones with their own charge limit hover around it for hours; that is not a new charge.
            if (now.level <= c.target - REARM) s = s.copy(targetFor = -1)
            if (c.targetOn && !s.skipTarget && now.level >= c.target) {
                val again = s.snoozeUntil in 1..t
                val repeat = again || c.repeatMin > 0 && s.snoozeUntil == 0L && !reallyFull && s.targetFor == c.target && t - s.targetAt >= c.repeatMin * 60_000L
                if (s.targetFor != c.target || repeat) {
                    s = s.copy(targetFor = c.target, targetAt = t, snoozeUntil = 0)
                    out += Alert.TARGET
                }
            }
            if (c.fullOn && reallyFull && !s.full) { s = s.copy(full = true); out += Alert.FULL }
        } else {
            if (s.unpluggedAt < 0) s = s.copy(unpluggedAt = t)
            // A loose plug drops out for a second or two; only a real unplug starts over.
            if (t - s.unpluggedAt >= UNPLUG_HOLD) {
                s = s.copy(targetFor = -1, full = false, snoozeUntil = 0, skipTarget = s.skipTarget && !s.skipUsed, skipUsed = false)
            }
            if (now.level > c.low + 2) s = s.copy(low = false)
            if (c.lowOn && now.level <= c.low && !s.low) { s = s.copy(low = true); out += Alert.LOW }
            if (c.drainOn && idlePctPerHour != null) {
                val limit = maxOf(3.0, usualIdlePctPerHour * 3)
                if (idlePctPerHour > limit && (s.drainAt == 0L || t - s.drainAt > DRAIN_COOLDOWN)) {
                    s = s.copy(drainAt = t.coerceAtLeast(1))
                    out += Alert.DRAIN
                }
            }
        }
        if (now.tempC < c.hotC - 3) s = s.copy(hot = false)
        if (c.hotOn && now.tempC >= c.hotC && !s.hot) { s = s.copy(hot = true); out += Alert.HOT }
        if (now.tempC > c.coldC + 3) s = s.copy(cold = false)
        if (c.coldOn && now.tempC <= c.coldC && !s.cold) { s = s.copy(cold = true); out += Alert.COLD }
        resolved = buildSet {
            if (state.low && !s.low) add(Alert.LOW)
            if (state.hot && !s.hot) add(Alert.HOT)
            if (state.cold && !s.cold) add(Alert.COLD)
            if (now.charging) add(Alert.DRAIN)
        }
        state = s
        return out
    }

    companion object {
        private const val REARM = 5
        private const val UNPLUG_HOLD = 60_000L
        private const val DRAIN_COOLDOWN = 6 * 3_600_000L

        /** True inside a daily quiet window, which may wrap past midnight. Values are minutes of the day. */
        fun inQuietHours(nowMin: Int, start: Int, end: Int): Boolean = when {
            start == end -> false
            start < end -> nowMin in start until end
            else -> nowMin >= start || nowMin < end
        }
    }
}

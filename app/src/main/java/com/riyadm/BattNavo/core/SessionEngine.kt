package com.riyadm.BattNavo.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class MeasureConfig(
    /** Use the hardware charge counter instead of integrating current. */
    val useCounter: Boolean = false,
    /** Best known capacity, used only when nothing better can split a percentage into mAh. */
    val capacityMah: Double = 0.0,
)

/**
 * Turns consecutive snapshots into sessions. Pure logic: no Android classes and no clock of its own.
 *
 * Charge inside an interval comes from the hardware counter when it is trustworthy, because it keeps
 * counting while the phone sleeps. Otherwise current is integrated over awake time, and the charge
 * used during deep sleep is recovered from the next change in battery level.
 */
class SessionEngine {
    var session: Session? = null
        private set
    var last: Snapshot? = null
        private set

    // Accumulated since the last change of battery level.
    private var pendOn = 0.0
    private var pendAwake = 0.0
    private var pendSleep = 0.0
    private var pendOnMs = 0L
    private var pendAwakeMs = 0L
    private var pendSleepMs = 0L

    /** Furthest level reached in the direction of the session, so a level that flickers counts once. */
    private var extreme = 0
    /** When the "really full" condition began, on the elapsed clock. */
    private var fullSince: Long? = null

    data class Step(val closed: Session?, val current: Session, val started: Boolean, val deltaMah: Double, val sleepMs: Long, val clockShift: Long = 0)

    fun step(now: Snapshot, cfg: MeasureConfig): Step {
        val prev = last
        val s = session
        last = now
        if (s == null || prev == null || s.charging != now.charging) {
            // The time since the last reading still belongs to the session that is ending.
            val closed = if (s != null && prev != null) {
                advance(s, prev, now.copy(plug = prev.plug, currentMa = prev.currentMa), cfg).first
            } else s
            val fresh = newSession(now)
            session = fresh
            return Step(closed?.copy(open = false), fresh, true, 0.0, 0)
        }
        // The user or the network set the clock: move the session along instead of stretching it.
        val shift = (now.wallMs - prev.wallMs) - (now.elapsedMs - prev.elapsedMs)
        val moved = if (abs(shift) > CLOCK_JUMP) shift else 0L
        val base = if (moved == 0L) s else {
            s.copy(startTime = s.startTime + moved, endTime = s.endTime + moved, fullTime = s.fullTime?.plus(moved))
        }
        val (next, delta, slept) = advance(base, prev, now, cfg)
        session = next
        return Step(null, next, false, delta, slept, moved)
    }

    /** Forget everything, after the session has been stored by the caller. */
    fun reset() {
        session = null
        last = null
        clearPending()
    }

    /**
     * The meaning of the readings changed (unit, direction or number of cells). Continue from [now]
     * and correct what was already counted by [factor].
     */
    fun rebase(now: Snapshot, factor: Double) {
        last = now
        pendOn = abs(pendOn * factor); pendAwake = abs(pendAwake * factor); pendSleep = abs(pendSleep * factor)
        session = session?.let {
            it.copy(
                onMah = abs(it.onMah * factor), awakeMah = abs(it.awakeMah * factor), sleepMah = abs(it.sleepMah * factor), gapMah = abs(it.gapMah * factor),
                energyMwh = abs(it.energyMwh * factor), peakMa = it.peakMa * factor, peakMw = it.peakMw * factor,
                counted = false, edgeLevel0 = null, edgeMah0 = null, edgeLevel1 = null, edgeMah1 = null, edgeCounter = null, steps = null,
            )
        }
    }

    /**
     * Continue [stored] after the process restarted, or start over when that would be misleading.
     * Returns the closed session when a new one had to be started.
     */
    fun resume(stored: Session, now: Snapshot, lastCounterMah: Double?, cfg: MeasureConfig): Session? {
        val gap = now.wallMs - stored.endTime
        val full = stored.fullTime != null
        val levelFits = if (stored.charging) now.level >= stored.endLevel - (if (full) 10 else 1) else now.level <= stored.endLevel + 1
        val sameRun = stored.open && stored.charging == now.charging && levelFits && gap in 0..MAX_RESUME_GAP
        last = now
        if (!sameRun) {
            session = newSession(now)
            return stored.copy(open = false)
        }
        clearPending()
        extreme = stored.endLevel
        if (full) {
            session = stored.copy(endTime = now.wallMs)
            return null
        }
        val pct = if (stored.charging) now.level - stored.endLevel else stored.endLevel - now.level
        if (pct > 0) extreme = now.level
        val counted = if (cfg.useCounter && lastCounterMah != null && now.counterMah != null) {
            abs(now.counterMah - lastCounterMah)
        } else {
            pct.coerceAtLeast(0) * cfg.capacityMah / 100
        }
        val material = gap > MATERIAL_GAP
        val exact = cfg.useCounter && lastCounterMah != null && now.counterMah != null
        // A guessed amount must not end up as evidence, so exact measuring starts over after it.
        val base = if (exact || pct <= 0) stored else stored.copy(counted = false, edgeLevel0 = null, edgeMah0 = null, edgeLevel1 = null, edgeMah1 = null, edgeCounter = null, steps = null)
        session = base.copy(
            endTime = now.wallMs,
            endLevel = now.level,
            gapMs = stored.gapMs + gap,
            gapPct = stored.gapPct + pct.coerceAtLeast(0),
            gapMah = stored.gapMah + counted,
            gaps = stored.gaps + if (material) 1 else 0,
        )
        return null
    }

    private fun newSession(now: Snapshot): Session {
        clearPending()
        extreme = now.level
        fullSince = null
        return Session(
            charging = now.charging,
            startTime = now.wallMs,
            endTime = now.wallMs,
            startLevel = now.level,
            endLevel = now.level,
            minTempC = now.tempC,
            maxTempC = now.tempC,
            plug = now.plug.name,
            measured = now.currentMa != null,
        )
    }

    fun attachId(id: Long) {
        session = session?.copy(id = id)
    }

    fun update(transform: (Session) -> Session) {
        session = session?.let(transform)
    }

    private fun clearPending() {
        pendOn = 0.0; pendAwake = 0.0; pendSleep = 0.0
        pendOnMs = 0; pendAwakeMs = 0; pendSleepMs = 0
    }

    private fun advance(s0: Session, prev: Snapshot, now: Snapshot, cfg: MeasureConfig): Triple<Session, Double, Long> {
        val dt = (now.elapsedMs - prev.elapsedMs).coerceAtLeast(0)
        val up = (now.uptimeMs - prev.uptimeMs).coerceIn(0, dt)
        val slept = if (dt - up < MIN_SLEEP) 0L else dt - up
        val awakeMs = dt - slept
        val sign = if (s0.charging) 1.0 else -1.0

        // Once the battery is really full, trickle charge would only distort speed and capacity.
        val frozen = s0.fullTime != null
        val i0 = prev.currentMa
        val i1 = now.currentMa
        val avg = when {
            i0 != null && i1 != null -> (i0 + i1) / 2 * sign
            else -> (i1 ?: i0)?.times(sign)
        }
        val byCurrent = avg?.let { it * awakeMs / 3_600_000.0 }
        val byCounter = if (cfg.useCounter && prev.counterMah != null && now.counterMah != null) {
            (now.counterMah - prev.counterMah) * sign
        } else null

        var awakeMah = byCurrent ?: byCounter ?: 0.0
        var sleepMah = 0.0
        if (byCounter != null) {
            if (slept > 0) {
                val awakeShare = if (awakeMs < 2_000) 0.0 else max(0.0, awakeMah)
                awakeMah = min(awakeShare, max(0.0, byCounter))
                sleepMah = max(0.0, byCounter - awakeMah)
            } else {
                awakeMah = byCounter
            }
        }
        if (!s0.charging) awakeMah = max(0.0, awakeMah)
        if (frozen) {
            awakeMah = 0.0
            sleepMah = 0.0
        }
        val on = prev.screenOn
        // Hours spent waiting at the phone's own charge limit say nothing about how fast it charges.
        val waiting = frozen || s0.charging && prev.paused && now.paused
        val countMs = if (waiting) 0L else awakeMs
        val countSleep = if (waiting) 0L else slept
        if (on) { pendOn += awakeMah; pendOnMs += countMs } else { pendAwake += awakeMah; pendAwakeMs += countMs }
        pendSleep += sleepMah
        pendSleepMs += countSleep

        val power = now.powerW?.let { abs(it) * 1000 } ?: 0.0
        var s = s0.copy(
            endTime = now.wallMs,
            onMs = s0.onMs + if (on) countMs else 0,
            awakeMs = s0.awakeMs + if (on) 0 else countMs,
            sleepMs = s0.sleepMs + countSleep,
            onMah = s0.onMah + if (on) awakeMah else 0.0,
            awakeMah = s0.awakeMah + if (on) 0.0 else awakeMah,
            sleepMah = s0.sleepMah + sleepMah,
            energyMwh = s0.energyMwh + max(0.0, awakeMah + sleepMah) * now.voltageMv / 1000.0,
            minTempC = min(s0.minTempC, now.tempC),
            maxTempC = max(s0.maxTempC, now.tempC),
            tempMsSum = s0.tempMsSum + (prev.tempC + now.tempC) / 2.0 * (countMs + countSleep),
            peakMa = max(s0.peakMa, (i1 ?: 0.0) * sign),
            peakMw = max(s0.peakMw, if ((i1 ?: 0.0) * sign > 0) power else 0.0),
            counted = byCounter != null && (s0.counted || s0.activeMs + s0.gapMs == 0L),
            measured = s0.measured || i1 != null || byCounter != null,
            plug = if (now.charging) now.plug.name else s0.plug,
        )

        // After the battery is full its level may sag on the charger; that must not touch the result.
        if (!frozen) {
            val moved = if (s0.charging) now.level - extreme else extreme - now.level
            if (moved > 0) {
                extreme = now.level
                // Only for drain: filling in charge this way would make health confirm itself.
                if (!s0.charging && byCounter == null && pendSleepMs > 0 && cfg.capacityMah > 0 && s.measured) {
                    val missing = max(0.0, moved * cfg.capacityMah / 100 - pendOn - pendAwake)
                    pendSleep += missing
                    s = s.copy(sleepMah = s.sleepMah + missing)
                }
                val useMah = pendOn + pendAwake + pendSleep > 0.01
                val wOn = if (useMah) max(0.0, pendOn) else pendOnMs.toDouble()
                val wAwake = if (useMah) max(0.0, pendAwake) else pendAwakeMs.toDouble()
                val wSleep = if (useMah) max(0.0, pendSleep) else pendSleepMs.toDouble()
                val sum = wOn + wAwake + wSleep
                s = if (sum > 0) {
                    s.copy(
                        onPct = s.onPct + moved * wOn / sum,
                        awakePct = s.awakePct + moved * wAwake / sum,
                        sleepPct = s.sleepPct + moved * wSleep / sum,
                    )
                } else if (on) s.copy(onPct = s.onPct + moved) else s.copy(awakePct = s.awakePct + moved)
                val total = s.totalMah
                val before = s.edgeMah1
                val steps = if (before == null) null else {
                    // A phone that slept through several percent reports them at once; share them out evenly.
                    val each = ((total - before) / moved * 10).roundToInt().toString()
                    (listOfNotNull(s.steps) + List(moved) { each }).joinToString(",")
                }
                s = s.copy(
                    steps = steps,
                    edgeLevel0 = s.edgeLevel0 ?: now.level, edgeMah0 = s.edgeMah0 ?: total,
                    edgeLevel1 = now.level, edgeMah1 = total, edgeCounter = now.counterMah,
                )
                clearPending()
            }
            s = s.copy(endLevel = now.level)
        }

        if (s.charging && s.fullTime == null) {
            // One low reading can be a load spike or the charger renegotiating, so wait for it to last.
            val since = if (isReallyFull(now, cfg)) fullSince ?: now.elapsedMs else null
            fullSince = since
            if (since != null && now.elapsedMs - since >= FULL_HOLD) s = s.copy(fullTime = now.wallMs, fullCounter = now.counterMah)
        }
        return Triple(s, awakeMah + sleepMah, slept)
    }

    companion object {
        private const val MIN_SLEEP = 1_500L
        private const val CLOCK_JUMP = 60_000L
        private const val FULL_HOLD = 2 * 60_000L
        const val MATERIAL_GAP = 5 * 60_000L
        const val MAX_RESUME_GAP = 12 * 3_600_000L

        /** Phones often show 100 % long before current stops flowing, so look at the current too. */
        fun isReallyFull(now: Snapshot, cfg: MeasureConfig): Boolean {
            if (!now.charging || now.level < 100) return false
            val i = now.currentMa ?: return now.full
            val cutoff = if (cfg.capacityMah > 0) cfg.capacityMah * 0.02 else 80.0
            return now.full && i < cutoff * 2.5 || i in -cutoff..cutoff
        }
    }
}

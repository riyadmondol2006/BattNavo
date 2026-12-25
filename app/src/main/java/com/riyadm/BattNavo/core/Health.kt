package com.riyadm.BattNavo.core

import kotlin.math.abs
import kotlin.math.sqrt

enum class Validity { VALID, OLD_BATTERY, NOT_CHARGE, OPEN, NO_CURRENT, TOO_SHORT, GAP, OUTLIER_HIGH, OUTLIER_LOW, EXCLUDED }

data class HealthRules(
    val designMah: Double,
    val minDelta: Int = 60,
    val ignoreHigh: Boolean = true,
    val ignoreLow: Boolean = true,
    /** When the current battery was fitted. Earlier charges stay in the history but say nothing about it. */
    val since: Long = 0,
)

data class HealthPoint(val session: Session, val capacityMah: Double, val movingAvgMah: Double)

data class Trend(val slopePerMs: Double, val intercept: Double, val t0: Long) {
    fun at(time: Long) = intercept + slopePerMs * (time - t0)
    val perYear get() = slopePerMs * YEAR_MS
    companion object { const val YEAR_MS = 365.25 * 86_400_000.0 }
}

enum class Confidence { NONE, LOW, MEDIUM, HIGH }

data class HealthSummary(
    val capacityMah: Double?,
    val lowMah: Double?,
    val highMah: Double?,
    val percent: Double?,
    val confidence: Confidence,
    /** True when only short charges are available yet. */
    val provisional: Boolean,
    val points: List<HealthPoint>,
    val trend: Trend?,
    val chargedMah: Double,
    val sessionsUsed: Int,
)

object Health {
    const val WINDOW = 5
    private const val PROVISIONAL_DELTA = 15

    fun capacityOf(s: Session): Double? {
        val pct = s.levelDelta
        val mah = s.totalMah
        return if (pct <= 0 || mah <= 0.0 || !s.measured) null else mah / pct * 100
    }

    fun validity(s: Session, r: HealthRules, minDelta: Int = r.minDelta): Validity {
        val cap = capacityOf(s)
        return when {
            !s.charging -> Validity.NOT_CHARGE
            s.startTime < r.since -> Validity.OLD_BATTERY
            s.excluded -> Validity.EXCLUDED
            s.open && s.fullTime == null && s.levelDelta < minDelta -> Validity.OPEN
            s.levelDelta < minDelta -> Validity.TOO_SHORT
            cap == null -> Validity.NO_CURRENT
            s.gapMs > s.spanMs * 0.1 && s.gapPct >= 3 -> Validity.GAP
            // The phone slept while charging and nothing counted the charge meanwhile.
            s.sleepMs > s.spanMs * 0.1 && s.sleepMah <= 0.0 -> Validity.GAP
            r.designMah > 0 && r.ignoreHigh && cap > r.designMah * 1.25 -> Validity.OUTLIER_HIGH
            r.designMah > 0 && r.ignoreLow && cap < r.designMah * 0.60 -> Validity.OUTLIER_LOW
            else -> Validity.VALID
        }
    }

    fun summarize(sessions: List<Session>, r: HealthRules): HealthSummary {
        val charges = sessions.filter { it.charging && it.startTime >= r.since }.sortedBy { it.startTime }
        val valid = charges.filter { validity(it, r) == Validity.VALID }
        val provisional = valid.isEmpty()
        val used = if (!provisional) valid else charges.filter {
            it.levelDelta >= PROVISIONAL_DELTA && validity(it, r, PROVISIONAL_DELTA) == Validity.VALID
        }
        val points = used.mapIndexed { i, s ->
            val window = used.subList(maxOf(0, i - WINDOW + 1), i + 1)
            HealthPoint(s, capacityOf(s)!!, weighted(window))
        }
        if (points.isEmpty()) {
            return HealthSummary(null, null, null, null, Confidence.NONE, true, emptyList(), null, 0.0, 0)
        }
        val recent = points.takeLast(WINDOW)
        val cap = recent.last().movingAvgMah
        val spread = if (recent.size < 2) cap * if (provisional) 0.15 else 0.06 else {
            val sd = sqrt(recent.sumOf { (it.capacityMah - cap) * (it.capacityMah - cap) } / (recent.size - 1))
            maxOf(sd * 2 / sqrt(recent.size.toDouble()), cap * 0.01)
        }
        val relative = spread / cap
        val confidence = when {
            provisional || recent.size < 2 -> Confidence.LOW
            recent.size >= WINDOW && relative < 0.05 -> Confidence.HIGH
            relative < 0.12 -> Confidence.MEDIUM
            else -> Confidence.LOW
        }
        return HealthSummary(
            capacityMah = cap,
            lowMah = cap - spread,
            highMah = cap + spread,
            percent = if (r.designMah > 0) cap / r.designMah * 100 else null,
            confidence = confidence,
            provisional = provisional,
            points = points,
            trend = if (provisional) null else trend(points),
            chargedMah = used.sumOf { it.totalMah },
            sessionsUsed = used.size,
        )
    }

    private fun weighted(list: List<Session>): Double {
        val w = list.sumOf { it.levelDelta }.toDouble()
        return list.sumOf { capacityOf(it)!! * it.levelDelta } / w
    }

    /** Least-squares line through the capacity points; needs a week of data to mean anything. */
    fun trend(points: List<HealthPoint>): Trend? {
        if (points.size < 3) return null
        val t0 = points.first().session.startTime
        if (points.last().session.startTime - t0 < 7 * 86_400_000L) return null
        val xs = points.map { (it.session.startTime - t0).toDouble() }
        val ys = points.map { it.capacityMah }
        val mx = xs.average()
        val my = ys.average()
        val den = xs.sumOf { (it - mx) * (it - mx) }
        if (abs(den) < 1.0) return null
        val slope = xs.indices.sumOf { (xs[it] - mx) * (ys[it] - my) } / den
        return Trend(slope, my - slope * mx, t0)
    }

    /** A dual-cell phone that reports one cell lands close to half of its design capacity. */
    fun looksDualCell(sessions: List<Session>, designMah: Double, dualCell: Boolean): Boolean {
        if (dualCell || designMah <= 0) return false
        val caps = sessions.filter { it.charging && !it.excluded && it.levelDelta >= 20 }
            .mapNotNull(::capacityOf).takeLast(5)
        return caps.size >= 2 && caps.all { it / designMah in 0.38..0.60 }
    }

    /** Newest charge that started at 15 % or lower and ran until current stopped. */
    fun lastFullCharge(sessions: List<Session>): Session? =
        sessions.filter { it.charging && it.fullTime != null && it.startLevel <= 15 }.maxByOrNull { it.startTime }
}

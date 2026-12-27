package com.riyadm.BattNavo.core

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.sqrt

enum class Validity { VALID, OLD_BATTERY, NOT_CHARGE, OPEN, NO_CURRENT, TOO_SHORT, GAP, OUTLIER_HIGH, OUTLIER_LOW, EXCLUDED }

data class HealthRules(
    val designMah: Double,
    /** Smallest change of level, in percent, that says anything about capacity. */
    val minSpan: Int = 15,
    val ignoreHigh: Boolean = true,
    val ignoreLow: Boolean = true,
    /** When the current battery was fitted. Earlier charges stay in the history but say nothing about it. */
    val since: Long = 0,
)

/** How a capacity value was obtained, from most to least direct. */
enum class Method { FULL, LEVEL, SPAN }

/**
 * One measurement of capacity. [noise] differs from session to session and averages out;
 * [bias] comes from the phone's bent percentage scale and does not. Both are relative.
 */
data class Reading(val session: Session, val capacityMah: Double, val noise: Double, val bias: Double, val method: Method) {
    val sigma get() = sqrt(noise * noise + bias * bias)
    val time get() = session.endTime
}

data class HealthPoint(val session: Session, val capacityMah: Double, val estimateMah: Double, val method: Method)

data class Trend(val slopePerMs: Double, val intercept: Double, val t0: Long, /** False when the change is within the noise. */ val certain: Boolean) {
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
    /** True while the estimate is still too wide to rely on. */
    val provisional: Boolean,
    val points: List<HealthPoint>,
    val trend: Trend?,
    val chargedMah: Double,
    val sessionsUsed: Int,
)

/**
 * What each percent on the screen is worth on this phone. [share] sums to 1 and has 101 slots: one per
 * percent, and a last one for charge hidden behind "100 %", which many phones show too early and too long.
 * [known] is the part of the scale the phone has really been seen to cross.
 */
class Scale(share: DoubleArray, val known: Double, val topKnown: Boolean) {
    private val below = DoubleArray(SLOTS + 1).also { for (i in 0 until SLOTS) it[i + 1] = it[i] + share[i] }

    /** True part of a full battery between two shown levels; [FULL] stands for really full. */
    fun between(a: Int, b: Int) = abs(below[b.coerceIn(0, FULL)] - below[a.coerceIn(0, FULL)])

    companion object {
        const val SLOTS = 101
        const val FULL = 101
        val EVEN = Scale(DoubleArray(SLOTS) { if (it < 100) 0.01 else 0.0 }, 0.0, false)
    }
}

/** Phones bend the percentage differently on the way up and on the way down. */
class Scales(val up: Scale, val down: Scale) {
    fun of(s: Session) = if (s.charging) up else down

    companion object {
        val EVEN = Scales(Scale.EVEN, Scale.EVEN)
    }
}

/**
 * Capacity from many imperfect measurements.
 *
 * The percentage on screen is not the true state of charge. Phones stretch and squeeze it so that
 * 100 % arrives early and 0 % late; a Pixel 6 showed 75 % at a true 71 %, where mAh divided by percent
 * is 7 % low below that point and 16 % high above it. So the app first learns what every single percent
 * is worth. A whole battery is the sum of all hundred, and a session is judged by the true part it covers.
 */
object Health {
    private const val TAU = 90 * 86_400_000.0
    private const val WINDOW = 80
    private const val DAY = 86_400_000.0
    /** Error of the part of the scale that had to be guessed. */
    private const val GUESS = 0.08

    /** Charge per percent between the moments the level changed, which removes the rounding of the percentage. */
    fun capacityOf(s: Session): Double? = span(s)?.first

    /** Capacity and the percent it was measured over. */
    private fun span(s: Session): Pair<Double, Int>? {
        if (!s.measured) return null
        val l0 = s.edgeLevel0
        val q0 = s.edgeMah0
        if (l0 != null && q0 != null) {
            // Past 100 % the charge keeps flowing for a while; it belongs to the last percent.
            val full = s.charging && s.fullTime != null
            val l1 = if (full) 100 else s.edgeLevel1
            val q1 = if (full) s.totalMah else s.edgeMah1
            if (l1 != null && q1 != null) {
                val pct = abs(l1 - l0)
                if (pct >= 5 && q1 > q0) return (q1 - q0) / pct * 100 to pct
            }
        }
        // Sessions recorded before the exact moments were stored.
        val pct = s.levelDelta
        return if (pct <= 0 || s.totalMah <= 0.0) null else s.totalMah / pct * 100 to pct
    }

    fun validity(s: Session, r: HealthRules): Validity {
        val measured = span(s)
        val cap = measured?.first
        val pct = measured?.second ?: s.levelDelta
        return when {
            // Without a hardware counter, charge used during deep sleep is itself derived from capacity.
            !s.charging && !s.counted -> Validity.NOT_CHARGE
            s.startTime < r.since -> Validity.OLD_BATTERY
            s.excluded -> Validity.EXCLUDED
            s.open && s.fullTime == null && pct < r.minSpan -> Validity.OPEN
            pct < r.minSpan -> Validity.TOO_SHORT
            cap == null -> Validity.NO_CURRENT
            s.gapMs > s.spanMs * 0.1 && s.gapPct >= 3 && !s.counted -> Validity.GAP
            // The phone slept while charging and nothing counted the charge meanwhile.
            s.sleepMs > s.spanMs * 0.1 && s.sleepMah <= 0.0 -> Validity.GAP
            r.designMah > 0 && r.ignoreHigh && cap > r.designMah * 1.25 -> Validity.OUTLIER_HIGH
            r.designMah > 0 && r.ignoreLow && cap < r.designMah * 0.60 -> Validity.OUTLIER_LOW
            else -> Validity.VALID
        }
    }

    /** The counter with the true percentage at that instant: the level has just been reached or just been left. */
    private fun anchors(s: Session): List<Pair<Double, Double>> {
        val c1 = s.edgeCounter ?: return emptyList()
        val l1 = s.edgeLevel1 ?: return emptyList()
        val l0 = s.edgeLevel0 ?: return emptyList()
        if (!s.counted) return emptyList()
        val moved = (s.edgeMah1 ?: 0.0) - (s.edgeMah0 ?: 0.0)
        // Some phones cut the percentage off, others (the Pixel 6) round it, so take the middle of the two.
        val shift = if (s.charging) -0.25 else 0.75
        return listOf(l0 + shift to if (s.charging) c1 - moved else c1 + moved, l1 + shift to c1)
    }

    /** Discharges that began at a really full battery, so their very first mAh is known to come from the top. */
    private fun startedFull(sessions: List<Session>): Set<Long> = sessions.zipWithNext()
        .filter { (a, b) -> a.charging && a.fullTime != null && !b.charging && b.startTime - a.endTime < 10 * 60_000L }
        .mapTo(HashSet()) { it.second.startTime }

    /** Slots this session crossed, each with its charge. Slot 40 lies between 40 and 41 %. */
    private fun slots(s: Session, fromFull: Boolean): List<Pair<Int, Double>> {
        val l0 = s.edgeLevel0 ?: return emptyList()
        val list = s.steps?.split(',').orEmpty().mapNotNull { it.toIntOrNull() }.mapIndexedNotNull { i, q ->
            val slot = if (s.charging) l0 + i else l0 - i
            if (slot in 0..99 && q > 0) slot to q / 10.0 else null
        }
        val hidden = when {
            s.charging && s.fullTime != null && s.edgeLevel1 == 100 -> s.totalMah - (s.edgeMah1 ?: s.totalMah)
            fromFull && l0 == 99 -> s.edgeMah0
            else -> null
        }
        return if (hidden != null) list + (100 to hidden.coerceAtLeast(0.0)) else list
    }

    fun scales(sessions: List<Session>, r: HealthRules): Scales {
        val full = startedFull(sessions)
        val (up, down) = sessions.filter { validity(it, r) == Validity.VALID }.takeLast(WINDOW * 2).partition { it.charging }
        val a = scale(up, full)
        val b = scale(down, full)
        return Scales(a ?: b ?: Scale.EVEN, b ?: a ?: Scale.EVEN)
    }

    /** Learns one scale. Slots never crossed take the value of their nearest neighbours. */
    private fun scale(usable: List<Session>, fromFull: Set<Long>): Scale? {
        val newest = usable.lastOrNull()?.startTime ?: return null
        val sum = DoubleArray(Scale.SLOTS)
        val weight = DoubleArray(Scale.SLOTS)
        usable.forEach { s ->
            val w = exp(-(newest - s.startTime) / TAU)
            val (inner, top) = slots(s, s.startTime in fromFull).partition { it.first < 100 }
            top.forEach { sum[100] += w * it.second; weight[100] += w }
            // One reading per percent is coarse, so each is averaged with its neighbours in the session.
            inner.indices.forEach { i ->
                val near = inner.subList(maxOf(0, i - 2), minOf(inner.size, i + 3))
                sum[inner[i].first] += w * near.sumOf { it.second } / near.size
                weight[inner[i].first] += w
            }
        }
        val seen = (0..99).filter { weight[it] > 0 }
        if (seen.size < 10) return null
        val value = DoubleArray(Scale.SLOTS)
        seen.forEach { value[it] = sum[it] / weight[it] }
        if (weight[100] > 0) value[100] = sum[100] / weight[100]
        fun edge(from: List<Int>) = from.sumOf { value[it] } / from.size
        val filled = value.copyOf()
        for (i in 0..99) if (weight[i] <= 0) {
            val lower = seen.filter { it < i }.takeLast(8)
            val upper = seen.filter { it > i }.take(8)
            filled[i] = when {
                lower.isEmpty() -> edge(upper)
                upper.isEmpty() -> edge(lower)
                else -> {
                    val f = (i - lower.last()).toDouble() / (upper.first() - lower.last())
                    edge(lower) * (1 - f) + edge(upper) * f
                }
            }
        }
        val total = filled.sum()
        return Scale(DoubleArray(Scale.SLOTS) { filled[it] / total }, seen.size / 100.0, weight[100] > 0)
    }

    /**
     * Whether the counter tells how much is in the battery, rather than how much has moved since some
     * arbitrary moment. If it does, its line through all levels has to pass close to zero.
     */
    fun counterIsAbsolute(sessions: List<Session>, designMah: Double): Boolean {
        val pts = sessions.takeLast(60).flatMap(::anchors).filter { it.first in 1.0..100.0 && it.second > 0 }
        if (pts.size < 2) return false
        val spread = pts.maxOf { it.first } - pts.minOf { it.first }
        if (spread >= 25) {
            val mx = pts.sumOf { it.first } / pts.size
            val my = pts.sumOf { it.second } / pts.size
            val slope = pts.sumOf { (it.first - mx) * (it.second - my) } / pts.sumOf { (it.first - mx) * (it.first - mx) }
            return slope > 0 && abs(my - slope * mx) < slope * 100 * 0.15
        }
        // Always the same narrow range: accept only values that agree with each other and with the design.
        if (pts.size < 6 || designMah <= 0) return false
        val ratios = pts.map { it.second / it.first * 100 }
        return ratios.max() / ratios.min() < 1.10 && ratios.all { it / designMah in 0.55..1.08 }
    }

    /** Best single measurement a session offers, or null when it offers none. */
    fun reading(s: Session, r: HealthRules, absolute: Boolean, scales: Scales = Scales.EVEN, fromFull: Boolean = false): Reading? {
        if (s.excluded || s.startTime < r.since || !s.measured) return null
        val scale = scales.of(s)
        val cold = if (s.activeMs > 0 && s.avgTempC < 12) 0.04 else 0.0
        val meter = if (s.counted) 0.01 else 0.03
        fun noise(rounding: Double) = sqrt(rounding * rounding + meter * meter + cold * cold + 0.012 * 0.012)
        val hidden = if (scale.topKnown) 0.0 else 0.01
        // Until the scale is learned, its bend is anyone's guess. A Pixel 6 read this way was 5 % low at 79 %.
        val guess = GUESS + 0.12 * (1 - scale.known)
        val options = buildList {
            val full = s.fullCounter
            if (absolute && s.charging && s.fullTime != null && full != null) add(Reading(s, full, noise(0.0), 0.008, Method.FULL))
            anchors(s).lastOrNull()?.takeIf { absolute && it.first >= 50 }?.let { (level, counter) ->
                val slot = ceil(level).toInt()
                val part = scale.between(0, slot) * level / slot
                add(Reading(s, counter / part, noise(0.6 / level), 0.015 + hidden + guess * (1 - part), Method.LEVEL))
            }
            if (validity(s, r) == Validity.VALID) span(s)?.let { (even, pct) ->
                val l0 = s.edgeLevel0
                val l1 = s.edgeLevel1
                val m0 = s.edgeMah0
                val m1 = s.edgeMah1
                val reachedFull = s.charging && s.fullTime != null
                val (charge, part) = when {
                    l0 == null || l1 == null || m0 == null || m1 == null || !reachedFull && abs(l1 - l0) < 5 -> even * pct / 100 to scale.between(s.startLevel, s.endLevel)
                    reachedFull -> s.totalMah - m0 to scale.between(l0, Scale.FULL)
                    s.charging -> m1 - m0 to scale.between(l0, l1)
                    fromFull -> m1 to scale.between(l1 + 1, Scale.FULL)
                    else -> m1 - m0 to scale.between(l1 + 1, l0 + 1)
                }
                val rounding = (if (l0 != null) 0.4 else 0.9) / pct
                if (part > 0.03) add(Reading(s, charge / part, noise(rounding), 0.015 + hidden + guess * (1 - maxOf(scale.known, part)), Method.SPAN))
            }
        }.filter {
            r.designMah <= 0 || (!r.ignoreHigh || it.capacityMah <= r.designMah * 1.25) && (!r.ignoreLow || it.capacityMah >= r.designMah * 0.60)
        }
        return options.minByOrNull { it.sigma }
    }

    private class Estimate(val value: Double, val margin: Double)

    /** Weighted by precision and age, with a soft limit on how far a single odd reading can pull. */
    private fun fuse(all: List<Reading>, at: Long): Estimate {
        val w = all.map { exp(-(at - it.time).coerceAtLeast(0) / TAU) / (it.sigma * it.sigma) }
        val order = all.indices.sortedBy { all[it].capacityMah }
        val half = w.sum() / 2
        var run = 0.0
        var m = all[order.first { run += w[it]; run >= half }].capacityMah
        var g = w
        repeat(4) {
            g = all.indices.map { i ->
                val z = abs(all[i].capacityMah - m) / (m * all[i].sigma)
                w[i] * if (z > 1.5) 1.5 / z else 1.0
            }
            m = all.indices.sumOf { g[it] * all[it].capacityMah } / g.sum()
        }
        val sum = g.sum()
        val expected = sqrt(all.indices.sumOf { (g[it] * all[it].noise) * (g[it] * all[it].noise) }) / sum
        val effective = sum * sum / g.sumOf { it * it }
        val scatter = sqrt(all.indices.sumOf { g[it] * (all[it].capacityMah / m - 1) * (all[it].capacityMah / m - 1) } / sum / effective)
        val bias = all.indices.sumOf { g[it] * all[it].bias } / sum
        val random = 1.7 * maxOf(expected, scatter)
        return Estimate(m, m * sqrt(random * random + bias * bias))
    }

    fun summarize(sessions: List<Session>, r: HealthRules): HealthSummary {
        val current = sessions.filter { it.startTime >= r.since }.sortedBy { it.startTime }
        val absolute = counterIsAbsolute(current, r.designMah)
        val scales = scales(current, r)
        val full = startedFull(current)
        val readings = current.mapNotNull { reading(it, r, absolute, scales, it.startTime in full) }.takeLast(500)
        if (readings.isEmpty()) {
            return HealthSummary(null, null, null, null, Confidence.NONE, true, emptyList(), null, 0.0, 0)
        }
        val points = readings.mapIndexed { i, x ->
            HealthPoint(x.session, x.capacityMah, fuse(readings.subList(maxOf(0, i - WINDOW + 1), i + 1), x.time).value, x.method)
        }
        val now = fuse(readings.takeLast(WINDOW), readings.last().time)
        val relative = now.margin / now.value
        return HealthSummary(
            capacityMah = now.value,
            lowMah = now.value - now.margin,
            highMah = now.value + now.margin,
            percent = if (r.designMah > 0) now.value / r.designMah * 100 else null,
            confidence = when {
                relative < 0.04 && readings.size >= 3 -> Confidence.HIGH
                relative < 0.08 -> Confidence.MEDIUM
                else -> Confidence.LOW
            },
            provisional = relative > 0.10,
            points = points,
            trend = trend(readings),
            chargedMah = readings.sumOf { it.session.totalMah },
            sessionsUsed = readings.size,
        )
    }

    /** Weighted line through readings of one kind, because each kind has its own constant error. */
    fun trend(readings: List<Reading>): Trend? {
        val list = readings.groupBy { it.method }.values.maxByOrNull { l -> l.sumOf { 1 / (it.sigma * it.sigma) } } ?: return null
        if (list.size < 5) return null
        val t0 = list.first().time
        if (list.last().time - t0 < 28 * DAY) return null
        val w = list.map { 1 / (it.sigma * it.sigma) }
        val sw = w.sum()
        val xs = list.map { (it.time - t0).toDouble() }
        val ys = list.map { it.capacityMah }
        val mx = xs.indices.sumOf { w[it] * xs[it] } / sw
        val my = ys.indices.sumOf { w[it] * ys[it] } / sw
        val sxx = xs.indices.sumOf { w[it] * (xs[it] - mx) * (xs[it] - mx) }
        if (sxx <= 0) return null
        val slope = xs.indices.sumOf { w[it] * (xs[it] - mx) * (ys[it] - my) } / sxx
        val icept = my - slope * mx
        val rest = xs.indices.sumOf { val e = ys[it] - icept - slope * xs[it]; w[it] * e * e } / (list.size - 2)
        // Batteries do not heal, so a rising line is noise by definition.
        val certain = slope < 0 && -slope > 2 * sqrt(rest / sxx)
        return Trend(slope, icept, t0, certain)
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

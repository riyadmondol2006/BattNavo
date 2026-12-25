package com.riyadm.BattNavo.core

import kotlin.math.abs

/** How this phone reports current. */
enum class CurrentUnit(val toMa: Double) { MICROAMP(0.001), MILLIAMP(1.0), TENTH_MILLIAMP(0.1) }

/**
 * What the sign of the raw reading means. Some phones report only a magnitude, in which case the
 * charger connection has to supply the direction.
 */
enum class CurrentSign { STANDARD, REVERSED, UNSIGNED }

data class Calibration(val unit: CurrentUnit, val sign: CurrentSign, val updateMs: Long?, val medianMa: Double)

/** Applies unit, cell count and direction to a raw reading. Positive flows into the battery. */
fun calibrated(raw: Long, unit: CurrentUnit, sign: CurrentSign, cells: Int, charging: Boolean): Double {
    val ma = raw * unit.toMa * cells
    return when (sign) {
        CurrentSign.STANDARD -> ma
        CurrentSign.REVERSED -> -ma
        CurrentSign.UNSIGNED -> if (charging) abs(ma) else -abs(ma)
    }
}

/**
 * Works out unit and direction of the raw current reading. Android specifies microamps with
 * positive meaning "into the battery", but several manufacturers do something else.
 */
object Calibrator {
    /** [readings] are (time, raw) pairs taken with the charger disconnected. Null means no sensor. */
    fun analyse(readings: List<Pair<Long, Long>>, discharging: Boolean = true): Calibration? {
        val raw = readings.map { it.second }.filter { it != 0L && it != Long.MIN_VALUE && it != Int.MIN_VALUE.toLong() }
        if (raw.size < 3) return null
        val median = raw.sorted()[raw.size / 2]
        val unit = unitFor(raw.maxOf { abs(it) })
        val negative = raw.count { it < 0 } > raw.size / 2
        // Out of the battery must be negative. A phone without signs looks reversed here; the first
        // charge tells the two apart, see [contradicts].
        val sign = if (discharging == negative) CurrentSign.STANDARD else CurrentSign.REVERSED
        val changes = readings.zipWithNext().filter { (a, b) -> a.second != b.second }.map { it.second.first }
        val update = if (changes.size >= 2) (changes.last() - changes.first()) / (changes.size - 1) else null
        return Calibration(unit, sign, update, abs(median) * unit.toMa)
    }

    /**
     * Direction from evidence: the sign of the raw reading seen while the level fell on battery and
     * while it rose on the charger. 0 means not observed yet.
     */
    fun signFrom(draining: Int, charging: Int): CurrentSign = when {
        draining != 0 && draining == charging -> CurrentSign.UNSIGNED
        draining != 0 -> if (draining < 0) CurrentSign.STANDARD else CurrentSign.REVERSED
        charging != 0 -> if (charging > 0) CurrentSign.STANDARD else CurrentSign.REVERSED
        else -> CurrentSign.STANDARD
    }

    /** A lit phone draws 80 to 3000 mA, which leaves no overlap between the plausible units. */
    fun unitFor(peakAbs: Long): CurrentUnit = if (peakAbs >= 12_000) CurrentUnit.MICROAMP else CurrentUnit.MILLIAMP
}

/**
 * Decides whether the hardware charge counter can be trusted. Some phones derive it from the
 * battery percentage, which would make every health estimate come out at exactly 100 %.
 */
class CounterProbe {
    private var lastValue: Double? = null
    private var steps = 0
    private var smallest = Double.MAX_VALUE
    private var counterSum = 0.0
    private var currentSum = 0.0

    /** Step over an interval that included deep sleep, which the integrated current cannot see. */
    fun skip(counterMah: Double?) {
        lastValue = counterMah
    }

    /** Feed awake intervals only. Returns true or false once decided, null while undecided. */
    fun feed(counterMah: Double?, currentMah: Double?, capacityMah: Double): Boolean? {
        if (counterMah == null || counterMah <= 0) return null
        val prev = lastValue
        lastValue = counterMah
        if (prev == null) return null
        val d = abs(counterMah - prev)
        if (d > 0.0005) {
            steps++
            if (d < smallest) smallest = d
            counterSum += d
        }
        if (currentMah != null) currentSum += abs(currentMah)
        val enough = maxOf(20.0, capacityMah * 0.02)
        if (currentSum < enough) return null
        if (steps < 4) return false
        val ratio = counterSum / currentSum
        return smallest < capacityMah.coerceAtLeast(1000.0) * 0.006 && ratio in 0.6..1.6
    }
}

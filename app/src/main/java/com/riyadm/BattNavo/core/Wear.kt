package com.riyadm.BattNavo.core

import kotlin.math.pow

/**
 * Battery wear model.
 *
 * Published lithium-ion ageing results agree on one rule of thumb: every 0.1 V taken off the peak
 * charge voltage roughly doubles cycle life. Each percent of charge is weighted by the cell voltage
 * at which it is stored, then normalised so that a 0 to 100 % charge costs exactly one cycle.
 */
object Wear {
    /** Typical open-circuit voltage of a phone cell at 0, 10, 20 ... 100 %. */
    private val ocv = doubleArrayOf(3.00, 3.60, 3.68, 3.73, 3.77, 3.82, 3.91, 3.99, 4.08, 4.15, 4.20)

    private val cumulative: DoubleArray = DoubleArray(101).also { sum ->
        for (p in 1..100) sum[p] = sum[p - 1] + 2.0.pow((voltage(p - 0.5) - ocv.last()) / 0.1)
        val total = sum[100]
        for (p in sum.indices) sum[p] /= total
    }

    private fun voltage(percent: Double): Double {
        val i = (percent / 10).toInt().coerceIn(0, 9)
        val f = percent / 10 - i
        return ocv[i] + (ocv[i + 1] - ocv[i]) * f
    }

    /** Wear in full-cycle equivalents for charging between two levels. */
    fun cycles(from: Int, to: Int): Double {
        val a = from.coerceIn(0, 100)
        val b = to.coerceIn(0, 100)
        return if (b <= a) 0.0 else cumulative[b] - cumulative[a]
    }

    /**
     * How much faster a cell ages than under comfortable conditions. Heat speeds up its chemistry,
     * roughly doubling for every 15 °C; charging in the cold or very fast plates lithium.
     */
    fun stress(avgTempC: Double, chargeRate: Double): Double {
        val heat = if (avgTempC > 30) 2.0.pow((avgTempC.coerceAtMost(60.0) - 30) / 15) else 1.0
        val cold = if (avgTempC < 10) 1 + (10 - avgTempC.coerceAtLeast(-20.0)) * 0.08 else 1.0
        val speed = if (chargeRate > 0.7) 1 + (chargeRate.coerceAtMost(5.0) - 0.7) * 0.4 else 1.0
        return heat * cold * speed
    }

    /** Wear of one recorded charge, including its temperature and speed. */
    fun of(s: Session, designMah: Double): Double = cycles(s.startLevel, s.endLevel) * stressOf(s, designMah)

    fun stressOf(s: Session, designMah: Double): Double {
        if (s.activeMs < 60_000) return 1.0
        val hours = s.activeMs / 3_600_000.0
        val rate = if (s.measured && designMah > 0) (s.onMah + s.offMah) / hours / designMah else 0.0
        return stress(s.avgTempC.toDouble(), rate.coerceAtLeast(0.0))
    }

    /** Charge delivered per cycle of wear, as a ratio. 1.0 equals a full 0 to 100 % charge. */
    fun efficiency(from: Int, to: Int): Double {
        val c = cycles(from, to)
        return if (c <= 0.0) 0.0 else (to - from) / 100.0 / c
    }

    /** Efficiency on a 0 to 5 scale. */
    fun score(efficiency: Double): Double = (efficiency / 2.5 * 5).coerceIn(0.0, 5.0)

    /** How much longer the battery lasts when charging stops at [target] rather than at 100 %. */
    fun lifespanGain(target: Int): Double = (efficiency(0, target) - 1).coerceAtLeast(0.0)
}

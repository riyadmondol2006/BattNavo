package com.riyadm.BattNavo.core

/** Drain rates over recent use. Percent per hour and mA for each kind of use. */
data class UsageProfile(
    val onPctH: Double,
    val offPctH: Double,
    val mixedPctH: Double,
    val onMa: Double?,
    val offMa: Double?,
    val mixedMa: Double?,
    val awakePctH: Double?,
    val sleepPctH: Double?,
    val onPct: Double,
    val offPct: Double,
    val onMs: Long,
    val offMs: Long,
    val sessions: Int,
    /** Not enough data yet, so the numbers lean on typical values. */
    val rough: Boolean,
) {
    fun remainingMs(level: Int, pctPerHour: Double): Long =
        if (pctPerHour <= 0) 0 else (level / pctPerHour * 3_600_000).toLong()
}

data class ChargeEstimate(val onMs: Long?, val offMs: Long?, val mixedMs: Long?)

object Predictor {
    // Typical values; they stand in for half an hour of screen time and two hours of standby.
    private const val PRIOR_ON = 12.0
    private const val PRIOR_OFF = 0.9
    private const val PRIOR_ON_H = 0.5
    private const val PRIOR_OFF_H = 2.0
    private const val PRIOR_ON_SHARE = 0.25

    fun profile(discharges: List<Session>): UsageProfile {
        val d = discharges.filter { !it.charging }
        val onH = d.sumOf { it.onMs } / 3_600_000.0
        val offH = d.sumOf { it.offMs } / 3_600_000.0
        val onPct = d.sumOf { it.onPct }
        val offPct = d.sumOf { it.offPct }
        val on = (onPct + PRIOR_ON * PRIOR_ON_H) / (onH + PRIOR_ON_H)
        val off = (offPct + PRIOR_OFF * PRIOR_OFF_H) / (offH + PRIOR_OFF_H)
        val share = (onH + PRIOR_ON_SHARE * 2) / (onH + offH + 2)
        val measured = d.any { it.measured }
        fun ma(mah: Double, h: Double) = if (measured && h > 0.05) mah / h else null
        fun rate(p: Double, h: Double) = if (h > 0.25) p / h else null
        return UsageProfile(
            onPctH = on,
            offPctH = off,
            mixedPctH = on * share + off * (1 - share),
            onMa = ma(d.sumOf { it.onMah }, onH),
            offMa = ma(d.sumOf { it.offMah }, offH),
            mixedMa = ma(d.sumOf { it.onMah + it.offMah }, onH + offH),
            awakePctH = rate(d.sumOf { it.awakePct }, d.sumOf { it.awakeMs } / 3_600_000.0),
            sleepPctH = rate(d.sumOf { it.sleepPct }, d.sumOf { it.sleepMs } / 3_600_000.0),
            onPct = onPct,
            offPct = offPct,
            onMs = d.sumOf { it.onMs },
            offMs = d.sumOf { it.offMs },
            sessions = d.size,
            rough = onH < 1 || offH < 4,
        )
    }

    /** Current tapers off near the top, so the last percents take longer. */
    private fun taper(p: Int) = if (p < 80) 1.0 else 1.0 - (p - 80) / 20.0 * 0.75

    fun chargeMs(level: Int, target: Int, pctPerHour: Double?): Long? {
        if (pctPerHour == null || pctPerHour < 0.5) return null
        if (level >= target) return 0
        val here = taper(level)
        val hours = (level until target).sumOf { 1.0 / (pctPerHour * taper(it) / here) }
        return (hours * 3_600_000).toLong()
    }

    /**
     * Time to reach [target]. [liveMa] is a smoothed reading, more useful than the session average
     * once charging slows down.
     */
    fun charge(s: Session, level: Int, target: Int, liveMa: Double?, screenOn: Boolean, capacityMah: Double): ChargeEstimate {
        fun rate(pct: Double, ms: Long) = if (ms > 120_000 && pct >= 1) pct / (ms / 3_600_000.0) else null
        val live = if (liveMa != null && capacityMah > 0 && liveMa > 0) liveMa / capacityMah * 100 else null
        val on = (if (screenOn) live else null) ?: rate(s.onPct, s.onMs)
        val off = (if (!screenOn) live else null) ?: rate(s.offPct, s.offMs)
        val mixed = live ?: rate(s.levelDelta.toDouble(), s.activeMs) ?: on ?: off
        return ChargeEstimate(chargeMs(level, target, on), chargeMs(level, target, off), chargeMs(level, target, mixed))
    }
}

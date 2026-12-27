package com.riyadm.BattNavo.core

enum class CycleSource { PHONE, ESTIMATE, NONE }

data class CycleReport(
    /** Cycles over the whole life of the battery, or null when nothing supports a number. */
    val total: Double?,
    val source: CycleSource,
    /** Full-charge equivalents BattNavo has seen itself. */
    val seen: Double,
    val perDay: Double?,
)

/** Counts full-charge equivalents: two charges from 50 to 100 % make one cycle. */
object Cycles {
    private const val DAY = 86_400_000.0

    /**
     * Charge that went in and out, halved, over the rated capacity. That is how the standard for
     * battery testing defines a cycle, and it also counts charge the shown percentage hides.
     */
    fun equivalent(sessions: List<Session>, designMah: Double): Double = sessions.sumOf { s ->
        if (s.measured && designMah > 0) s.totalMah.coerceAtLeast(0.0) / designMah else s.levelDelta.coerceAtLeast(0) / 100.0
    } / 2

    /**
     * [phoneCount] is what the phone reports, [since] when this battery went into service (0 if unknown).
     * Without a count from the phone, the years before the installation are filled in from current habits.
     */
    fun report(all: List<Session>, designMah: Double, phoneCount: Int?, since: Long, batterySince: Long, now: Long): CycleReport {
        val list = all.filter { it.startTime >= batterySince }
        val seen = equivalent(list, designMah)
        val first = list.minOfOrNull { it.startTime }
        val recentFrom = maxOf(first ?: now, now - (60 * DAY).toLong())
        val days = (now - recentFrom) / DAY
        val perDay = if (days >= 3) equivalent(list.filter { it.startTime >= recentFrom }, designMah) / days else null
        val start = if (batterySince > 0) batterySince else since
        return when {
            // The phone's own counter knows nothing about a new battery unless a workshop reset it.
            phoneCount != null && phoneCount > 0 && batterySince == 0L -> CycleReport(phoneCount.toDouble(), CycleSource.PHONE, seen, perDay)
            start > 0 && perDay != null && first != null && days >= 7 ->
                CycleReport(seen + perDay * ((first - start) / DAY).coerceAtLeast(0.0), CycleSource.ESTIMATE, seen, perDay)
            else -> CycleReport(null, CycleSource.NONE, seen, perDay)
        }
    }
}

package com.riyadm.BattNavo.core

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

data class NightReport(
    val start: Long,
    val end: Long,
    val startLevel: Int,
    val endLevel: Int,
    val sleepShare: Double,
    val pctPerHour: Double,
) {
    val drop get() = startLevel - endLevel
}

enum class Period { DAY, WEEK, MONTH }

data class Bucket(
    val start: LocalDate,
    val chargedPct: Double,
    val usedPct: Double,
    val usedMah: Double,
    val wear: Double,
    val screenOnMs: Long,
) {
    val efficiency: Double? get() = if (wear > 0.001) chargedPct / 100 / wear else null
}

object Reports {
    /** Longest unplugged, screen-off stretch inside the most recent night. */
    fun night(samples: List<Sample>, now: Long, zone: ZoneId, from: LocalTime = LocalTime.of(22, 0), to: LocalTime = LocalTime.of(9, 0)): NightReport? {
        val local = Instant.ofEpochMilli(now).atZone(zone)
        val endDay = if (local.toLocalTime() < LocalTime.of(5, 0)) local.toLocalDate().minusDays(1) else local.toLocalDate()
        val end = endDay.atTime(to).atZone(zone).toInstant().toEpochMilli()
        val start = endDay.minusDays(1).atTime(from).atZone(zone).toInstant().toEpochMilli()
        val run = mutableListOf<Sample>()
        var best: List<Sample> = emptyList()
        var lit = 0L
        fun span(l: List<Sample>) = if (l.size < 2) 0 else l.last().time - l.first().time
        fun close() {
            if (span(run) > span(best)) best = run.toList()
            run.clear()
            lit = 0
        }
        samples.asSequence().filter { it.time in start..minOf(end, now) }.sortedBy { it.time }.forEach { s ->
            if (s.charging) { close(); return@forEach }
            val p = run.lastOrNull()
            if (p != null && p.screenOn) lit += s.time - p.time
            // A glance at the clock does not end the night; ten minutes of use does.
            if (lit > 10 * 60_000L) close()
            if (run.isEmpty() && s.screenOn) return@forEach
            run += s
        }
        close()
        while (best.isNotEmpty() && best.last().screenOn) best = best.dropLast(1)
        val ms = span(best)
        if (ms < 2 * 3_600_000L) return null
        val slept = best.drop(1).sumOf { it.sleepMs }
        val a = best.first()
        val b = best.last()
        return NightReport(a.time, b.time, a.level, b.level, (slept.toDouble() / ms).coerceIn(0.0, 1.0), (a.level - b.level) / (ms / 3_600_000.0))
    }

    /** Screen-off drain over the last hour, or null while there is not enough screen-off data. */
    fun recentIdleRate(samples: List<Sample>, now: Long): Double? {
        val run = samples.filter { it.time > now - 3 * 3_600_000L }.sortedBy { it.time }
            .takeLastWhile { !it.screenOn && !it.charging }
        if (run.size < 2) return null
        val ms = run.last().time - run.first().time
        if (ms < 60 * 60_000L) return null
        return (run.first().level - run.last().level) / (ms / 3_600_000.0)
    }

    fun bucketStart(time: Long, period: Period, zone: ZoneId, weekStart: DayOfWeek = DayOfWeek.MONDAY): LocalDate {
        val d = Instant.ofEpochMilli(time).atZone(zone).toLocalDate()
        return when (period) {
            Period.DAY -> d
            Period.WEEK -> d.with(TemporalAdjusters.previousOrSame(weekStart))
            Period.MONTH -> d.withDayOfMonth(1)
        }
    }

    /** The last [count] periods, oldest first, including empty ones so the axis stays regular. */
    fun buckets(sessions: List<Session>, period: Period, count: Int, now: Long, zone: ZoneId, weekStart: DayOfWeek = DayOfWeek.MONDAY, designMah: Double = 0.0): List<Bucket> {
        val current = bucketStart(now, period, zone, weekStart)
        val starts = (count - 1 downTo 0).map {
            when (period) {
                Period.DAY -> current.minusDays(it.toLong())
                Period.WEEK -> current.minusWeeks(it.toLong())
                Period.MONTH -> current.minusMonths(it.toLong())
            }
        }
        fun next(d: LocalDate) = when (period) {
            Period.DAY -> d.plusDays(1)
            Period.WEEK -> d.plusWeeks(1)
            Period.MONTH -> d.plusMonths(1)
        }
        fun millis(d: LocalDate) = d.atStartOfDay(zone).toInstant().toEpochMilli()
        return starts.map { d ->
            val from = millis(d)
            val to = millis(next(d))
            var charged = 0.0
            var used = 0.0
            var mah = 0.0
            var wear = 0.0
            var lit = 0.0
            sessions.forEach { s ->
                // A session that runs past midnight counts towards each day by its share of time.
                val span = s.spanMs.coerceAtLeast(1)
                val share = (minOf(to, s.startTime + span) - maxOf(from, s.startTime)).coerceAtLeast(0).toDouble() / span
                if (share <= 0) return@forEach
                val pct = s.levelDelta.coerceAtLeast(0) * share
                if (s.charging) {
                    charged += pct
                    wear += Wear.of(s, designMah) * share
                } else {
                    used += pct
                    mah += s.totalMah * share
                    lit += s.onMs * share
                }
            }
            Bucket(d, charged, used, mah, wear, lit.toLong())
        }
    }
}

data class ChargerStats(val name: String, val sessions: Int, val avgW: Double, val peakW: Double, val avgMa: Double, val avgTempC: Double)

object Chargers {
    /** Compares chargers by screen-off power, since a lit screen eats part of what the charger delivers. */
    fun compare(sessions: List<Session>): List<ChargerStats> =
        sessions.filter { it.charging && it.measured && !it.charger.isNullOrBlank() && it.levelDelta >= 2 }
            .groupBy { it.charger!! }
            .mapNotNull { (name, list) ->
                fun mah(s: Session) = if (s.offMs > 300_000) s.offMah else s.onMah + s.offMah
                fun ms(s: Session) = if (s.offMs > 300_000) s.offMs else s.activeMs
                val hours = list.sumOf { ms(it) } / 3_600_000.0
                if (hours <= 0.01) return@mapNotNull null
                val ma = list.sumOf { mah(it) } / hours
                val energy = list.sumOf { it.energyMwh }
                val charge = list.sumOf { it.onMah + it.offMah }
                val volts = if (charge > 0) energy / charge else 3.9
                ChargerStats(name, list.size, ma * volts / 1000, list.maxOf { it.peakMw } / 1000, ma, list.map { it.avgTempC.toDouble() }.average())
            }
            .sortedByDescending { it.avgW }
}

object Versions {
    /** Build number from a release tag such as v1.0.42. */
    fun code(tag: String): Int? = tag.trim().removePrefix("v").split('.').takeIf { it.size == 3 }?.get(2)?.toIntOrNull()

    fun isNewer(tag: String, installed: String): Boolean {
        fun parts(v: String) = v.trim().removePrefix("v").substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val a = parts(tag)
        val b = parts(installed)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }
}

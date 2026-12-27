package com.riyadm.BattNavo.core

data class UidUse(val uid: Int, val packages: List<String>, val mah: Double, val awakeMs: Long, val alarms: Int)
data class Wakelock(val uid: Int, val packages: List<String>, val name: String, val ms: Long, val count: Int)
data class KernelWakelock(val name: String, val ms: Long, val count: Int)

/** What Android itself recorded since the last full charge. */
data class SystemStats(
    val batteryMs: Long,
    /** Capacity the fuel gauge has learned, in mAh. */
    val learnedMah: Double?,
    val apps: List<UidUse>, val wakelocks: List<Wakelock>, val kernel: List<KernelWakelock>)

/**
 * Reads the report of `dumpsys batterystats --charged`. The more regular `--checkin` format would need
 * a permission that reaches across user accounts, which is too much to ask for a statistic.
 */
object BatteryStatsParser {
    private val learned = Regex("""^\s+Last learned battery capacity: ([\d.]+) mAh""")
    private val total = Regex("""^\s+Time on battery: (.+?) \(""")
    private val power = Regex("""^\s+uid (\S+): ([\d.]+)""", RegexOption.IGNORE_CASE)
    private val partial = Regex("""^\s+Wake lock (\S+) (.*): ((?:\d+(?:d|h|ms|m|s) ?)+)\((\d+) times\)""")
    private val hardware = Regex("""^\s+Kernel Wake lock (.*): ((?:\d+(?:d|h|ms|m|s) ?)+)\((\d+) times\)""")
    private val section = Regex("""^  (\S+):$""")
    private val alarm = Regex("""^\s+Wakeup alarm (.*): (\d+) times""")
    private val part = Regex("""(\d+)(d|h|ms|m|s)""")

    /** "1d 2h 3m 4s 5ms" in milliseconds. */
    fun duration(text: String): Long = part.findAll(text).sumOf { m ->
        m.groupValues[1].toLong() * when (m.groupValues[2]) { "d" -> 86_400_000L; "h" -> 3_600_000L; "m" -> 60_000L; "s" -> 1_000L; else -> 1L }
    }

    /** "u0a143" is app 143 of user 0; plain numbers are system accounts. Null for isolated processes. */
    fun uid(text: String): Int? {
        text.toIntOrNull()?.let { return it }
        val m = Regex("""u(\d+)a(\d+)""").matchEntire(text) ?: return null
        return m.groupValues[1].toInt() * 100_000 + 10_000 + m.groupValues[2].toInt()
    }

    fun parse(lines: Sequence<String>, packages: (Int) -> List<String>): SystemStats? {
        val mah = HashMap<Int, Double>()
        val alarms = HashMap<Int, Int>()
        val locks = mutableListOf<Wakelock>()
        val kernel = mutableListOf<KernelWakelock>()
        var batteryMs = -1L
        var capacity: Double? = null
        var current: Int? = null
        var inPower = false
        lines.forEach { line ->
            if (batteryMs < 0) total.find(line)?.let { batteryMs = duration(it.groupValues[1]) }
            learned.find(line)?.let { capacity = it.groupValues[1].toDoubleOrNull()?.takeIf { v -> v > 0 } }
            if (line.trimStart().startsWith("Estimated power use")) inPower = true else if (line.isBlank()) inPower = false
            if (inPower) power.find(line)?.let { m -> uid(m.groupValues[1])?.let { mah[it] = m.groupValues[2].toDoubleOrNull() ?: 0.0 } }
            section.matchEntire(line)?.let { current = uid(it.groupValues[1]) }
            hardware.find(line)?.let { m ->
                val name = m.groupValues[1].trim()
                if (name.isNotEmpty()) kernel += KernelWakelock(name, duration(m.groupValues[2]), m.groupValues[3].toInt())
                return@forEach
            }
            partial.find(line)?.let { m ->
                uid(m.groupValues[1])?.let { u -> locks += Wakelock(u, packages(u), m.groupValues[2], duration(m.groupValues[3]), m.groupValues[4].toInt()) }
            }
            alarm.find(line)?.let { m -> current?.let { u -> alarms[u] = (alarms[u] ?: 0) + m.groupValues[2].toInt() } }
        }
        if (batteryMs < 0) return null
        val awake = locks.groupBy { it.uid }.mapValues { (_, l) -> l.sumOf { it.ms } }
        return SystemStats(
            batteryMs = batteryMs,
            learnedMah = capacity,
            apps = (mah.keys + awake.keys + alarms.filterValues { it > 0 }.keys).map { UidUse(it, packages(it), mah[it] ?: 0.0, awake[it] ?: 0, alarms[it] ?: 0) }
                .sortedByDescending { it.mah },
            wakelocks = locks.filter { it.ms > 0 }.sortedByDescending { it.ms },
            kernel = kernel.filter { it.ms > 0 }.sortedByDescending { it.ms },
        )
    }
}

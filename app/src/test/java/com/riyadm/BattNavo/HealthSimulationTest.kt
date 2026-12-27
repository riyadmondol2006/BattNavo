package com.riyadm.BattNavo

import com.riyadm.BattNavo.core.Health
import com.riyadm.BattNavo.core.HealthRules
import com.riyadm.BattNavo.core.MeasureConfig
import com.riyadm.BattNavo.core.Plug
import com.riyadm.BattNavo.core.Session
import com.riyadm.BattNavo.core.SessionEngine
import com.riyadm.BattNavo.core.Snapshot
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

/** How a simulated phone measures charge. */
private enum class Meter { ABSOLUTE, OFFSET, CURRENT_ONLY }

/** How it bends the percentage on the screen. */
private enum class Bend {
    /** Not at all. */
    NONE,
    /** One kink that never moves, placed at random. */
    FIXED,
    /** What Google's battery driver does: a new kink wherever the charger is plugged in or pulled. */
    SPLICED,
}

/**
 * A phone with a known capacity, so estimates can be checked against the truth. SPLICED follows a real
 * Pixel 6, whose fuel gauge said 70.57 % while the screen showed 74.55 % and whose curve ran through
 * (15, 15), (70.57, 74.55) and (100, 100).
 */
private class Phone(val capacity: Double, val meter: Meter, val bend: Bend, seed: Int, var real: Double = 0.6) {
    private val rnd = Random(seed)
    private val engine = SessionEngine()
    val closed = mutableListOf<Session>()
    private var wall = 1_700_000_000_000L
    private var elapsed = 10_000_000L
    private var uptime = 10_000_000L
    private var moved = 0.0
    private val gain = 1 + rnd.nextDouble(-0.02, 0.02)
    private val cfg = MeasureConfig(meter != Meter.CURRENT_ONLY, 4614.0)

    private var kinkReal = if (bend == Bend.FIXED) rnd.nextDouble(35.0, 85.0) else 60.0
    private var kinkShown = when (bend) { Bend.FIXED -> kinkReal + rnd.nextDouble(-5.0, 5.0); Bend.SPLICED -> 63.0; Bend.NONE -> 60.0 }
    private var plugged = false

    private fun ui(): Double {
        val r = real * 100
        if (bend == Bend.NONE) return r
        val top = 100.0
        return when {
            r <= 15 -> r
            r <= kinkReal -> 15 + (r - 15) * (kinkShown - 15) / (kinkReal - 15)
            kinkReal >= top -> kinkShown
            else -> kinkShown + (r - kinkReal) * (top - kinkShown) / (top - kinkReal)
        }.coerceIn(0.0, 100.0)
    }

    private fun splice(now: Boolean) {
        if (now == plugged) return
        val shown = ui()
        plugged = now
        if (bend != Bend.SPLICED || real < 0.2) return
        // Pulled at 100 %, the phone keeps showing 100 until the true level is down to about 95.
        if (!now && shown > 99.5) { kinkReal = 95.0; kinkShown = 100.0 } else { kinkReal = real * 100; kinkShown = shown }
    }

    private fun shown() = (ui() + 1e-9).toInt().coerceIn(0, 100)

    private fun tick(ms: Long, ma: Double, plugged: Boolean, screen: Boolean, asleep: Double = 0.0) {
        splice(plugged)
        val q = ma * ms / 3_600_000.0
        real = (real + q / capacity).coerceIn(0.0, 1.0)
        moved += q
        wall += ms; elapsed += ms; uptime += (ms * (1 - asleep)).toLong()
        val counter = when (meter) {
            Meter.ABSOLUTE -> real * capacity
            Meter.OFFSET -> 9_000 + moved
            Meter.CURRENT_ONLY -> null
        }?.let { Math.round(it / 2) * 2.0 }
        val step = engine.step(
            Snapshot(
                wallMs = wall, elapsedMs = elapsed, uptimeMs = uptime, level = shown(), currentMa = ma * gain * (1 + rnd.nextDouble(-0.08, 0.08)),
                voltageMv = 3900, tempC = 29f, counterMah = counter, plug = if (plugged) Plug.AC else Plug.NONE, full = plugged && real >= 0.9999, screenOn = screen,
            ), cfg,
        )
        step.closed?.let { closed += it.copy(id = closed.size + 1L) }
    }

    fun chargeTo(target: Int) {
        var guard = 0
        // A charger goes on until the battery is really full, whatever the screen says by then.
        while ((if (target == 100) real < 0.9999 else shown() < target) && guard++ < 5_000) tick(15_000, (1800 * if (real > 0.75) (1.06 - real) / 0.31 else 1.0).coerceAtLeast(120.0), true, false)
        if (target == 100) repeat(20) { tick(15_000, 5.0, true, false) }
    }

    fun drainTo(target: Int) {
        var guard = 0
        while (shown() > target && guard++ < 20_000) {
            if (guard % 5 == 0) tick(300_000, -40.0, false, false, 0.9) else tick(20_000, -550.0, false, true)
        }
    }
}

/** What version 1.0.3 did: rounded levels, only charges of 60 % or more, plain average of the last five. */
private fun previous(sessions: List<Session>): Double? {
    fun cap(s: Session) = s.totalMah / s.levelDelta * 100
    val charges = sessions.filter { it.charging && it.levelDelta > 0 }
    val used = charges.filter { it.levelDelta >= 60 }.ifEmpty { charges.filter { it.levelDelta >= 15 } }.takeLast(5)
    return if (used.isEmpty()) null else used.sumOf { cap(it) * it.levelDelta } / used.sumOf { it.levelDelta }
}

class HealthSimulationTest {
    private val habits: List<Pair<String, Phone.(Random) -> Unit>> = listOf(
        "20 to 100, every day" to { r -> drainTo(r.nextInt(12, 28)); chargeTo(100) },
        "30 to 80, stops early" to { r -> drainTo(r.nextInt(24, 36)); chargeTo(80) },
        "short top-ups" to { r -> drainTo(r.nextInt(48, 60)); chargeTo(r.nextInt(74, 86)) },
        "top-ups near full" to { r -> drainTo(r.nextInt(66, 78)); chargeTo(r.nextInt(94, 99)) },
        "mixed" to { r ->
            drainTo(r.nextInt(15, 70)); chargeTo(if (r.nextInt(6) == 0) 100 else r.nextInt(75, 95))
        },
    )

    @Test fun beatsThePreviousAlgorithmAndKnowsItsOwnError() {
        val table = StringBuilder("\n%-24s %-13s %8s %8s   %s\n".format("habit", "phone", "before", "now", "claimed range"))
        var before = 0.0
        var after = 0.0
        var inside = 0
        var n = 0
        for (bend in Bend.entries) for (meter in Meter.entries) for ((name, habit) in habits) {
            var a = 0.0
            var b = 0.0
            var claim = 0.0
            for (seed in 1..6) {
                val truth = 3100.0 + seed * 200
                val rnd = Random(seed * 31)
                val phone = Phone(truth, meter, bend, seed)
                repeat(20) { phone.habit(rnd) }
                val h = Health.summarize(phone.closed, HealthRules(4614.0))
                val old = previous(phone.closed)!!
                a += abs(old / truth - 1) / 6
                b += abs(h.capacityMah!! / truth - 1) / 6
                claim += (h.highMah!! - h.lowMah!!) / 2 / h.capacityMah!! / 6
                if (truth in h.lowMah!!..h.highMah!!) inside++
                n++
            }
            before += a
            after += b
            table.append("%-24s %-13s %7.1f%% %7.1f%%   ±%.1f%%\n".format(name, bend.name.take(7).lowercase() + " " + meter.name.take(4).lowercase(), a * 100, b * 100, claim * 100))
        }
        val runs = Bend.entries.size * Meter.entries.size * habits.size
        table.append("%-38s %7.1f%% %7.1f%%   true value inside the range: %d of %d\n".format("average error", before / runs * 100, after / runs * 100, inside, n))
        println(table)
        assertTrue("average error must at least halve", after < before / 2)
        assertTrue("average error stays below 1.5 %", after / runs < 0.015)
        assertTrue("the range has to be honest: $inside of $n", inside >= n * 0.9)
    }
}

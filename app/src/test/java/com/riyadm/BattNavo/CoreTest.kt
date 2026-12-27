package com.riyadm.BattNavo

import com.riyadm.BattNavo.core.Alert
import com.riyadm.BattNavo.core.AlertConfig
import com.riyadm.BattNavo.core.AlertEngine
import com.riyadm.BattNavo.core.BatteryStatsParser
import com.riyadm.BattNavo.core.Insights
import com.riyadm.BattNavo.core.OsUpdate
import com.riyadm.BattNavo.core.PlugCommand
import com.riyadm.BattNavo.core.PlugRules
import com.riyadm.BattNavo.core.Calibrator
import com.riyadm.BattNavo.core.Chargers
import com.riyadm.BattNavo.core.CounterProbe
import com.riyadm.BattNavo.core.CurrentSign
import com.riyadm.BattNavo.core.Method
import com.riyadm.BattNavo.core.Cycles
import com.riyadm.BattNavo.core.CycleSource
import com.riyadm.BattNavo.core.CurrentUnit
import com.riyadm.BattNavo.core.Health
import com.riyadm.BattNavo.core.HealthRules
import com.riyadm.BattNavo.core.MeasureConfig
import com.riyadm.BattNavo.core.Period
import com.riyadm.BattNavo.core.Plug
import com.riyadm.BattNavo.core.Predictor
import com.riyadm.BattNavo.core.Reports
import com.riyadm.BattNavo.core.Sample
import com.riyadm.BattNavo.core.Session
import com.riyadm.BattNavo.core.SessionEngine
import com.riyadm.BattNavo.core.Snapshot
import com.riyadm.BattNavo.core.Validity
import com.riyadm.BattNavo.core.Versions
import com.riyadm.BattNavo.core.Wear
import com.riyadm.BattNavo.core.calibrated
import com.riyadm.BattNavo.data.Backup
import com.riyadm.BattNavo.monitor.SmartPlug
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.math.abs

private const val MIN = 60_000L
private const val HOUR = 3_600_000L

private fun snap(
    t: Long, level: Int, ma: Double?, charging: Boolean = false, screenOn: Boolean = true, up: Long = t, counter: Double? = null, full: Boolean = false, temp: Float = 30f,
) = Snapshot(
    wallMs = 1_700_000_000_000 + t, elapsedMs = 1_000_000 + t, uptimeMs = 1_000_000 + up, level = level, currentMa = ma, voltageMv = 4000, tempC = temp,
    counterMah = counter, plug = if (charging) Plug.AC else Plug.NONE, full = full, screenOn = screenOn,
)

private fun charge(from: Int, to: Int, capacity: Double, day: Int = 0, id: Long = day.toLong() + 1) = Session(
    id = id, charging = true, startTime = 1_700_000_000_000 + day * 24 * HOUR, endTime = 1_700_000_000_000 + day * 24 * HOUR + HOUR, open = false,
    startLevel = from, endLevel = to, onMs = HOUR, onMah = capacity * (to - from) / 100, onPct = (to - from).toDouble(), measured = true, tempMsSum = 28.0 * HOUR,
)

class WearTest {
    @Test fun fullChargeIsOneCycle() = assertEquals(1.0, Wear.cycles(0, 100), 1e-9)

    @Test fun wearAddsUp() = assertEquals(Wear.cycles(10, 90), Wear.cycles(10, 40) + Wear.cycles(40, 90), 1e-9)

    @Test fun topOfTheBatteryCostsMost() {
        assertTrue(Wear.cycles(80, 100) > Wear.cycles(0, 80))
        assertTrue(Wear.efficiency(0, 80) > 1.5)
        assertTrue(Wear.efficiency(50, 100) < 1.0)
    }

    @Test fun heatColdAndSpeedCostExtra() {
        assertEquals(1.0, Wear.stress(25.0, 0.4), 0.0)
        assertEquals(2.0, Wear.stress(45.0, 0.4), 1e-9)
        assertTrue(Wear.stress(0.0, 0.4) > 1.5)
        assertTrue(Wear.stress(25.0, 1.5) in 1.2..1.5)
        val cool = charge(20, 80, 5000.0).copy(tempMsSum = 28.0 * HOUR)
        assertEquals(Wear.cycles(20, 80), Wear.of(cool, 5000.0), 1e-9)
        assertEquals(Wear.cycles(20, 80) * 2, Wear.of(cool.copy(tempMsSum = 45.0 * HOUR), 5000.0), 1e-9)
    }

    @Test fun emptyRangeIsFree() {
        assertEquals(0.0, Wear.cycles(80, 80), 0.0)
        assertEquals(0.0, Wear.cycles(80, 20), 0.0)
        assertEquals(0.0, Wear.efficiency(80, 80), 0.0)
    }
}

class SessionEngineTest {
    @Test fun integratesCurrentWhileDischarging() {
        val e = SessionEngine()
        val cfg = MeasureConfig(capacityMah = 4000.0)
        for (m in 0..60) e.step(snap(m * MIN, 80 - m / 6, -400.0), cfg)
        val s = e.session!!
        assertEquals(400.0, s.onMah, 1.0)
        assertEquals(HOUR, s.onMs)
        assertEquals(10.0, s.onPct, 1e-6)
        assertEquals(1600.0, s.energyMwh, 5.0)
    }

    @Test fun splitsDeepSleepFromAwakeUsingTheCounter() {
        val e = SessionEngine()
        val cfg = MeasureConfig(useCounter = true, capacityMah = 4000.0)
        e.step(snap(0, 50, -100.0, screenOn = false, counter = 2000.0), cfg)
        // One hour passes, the processor was awake for six minutes of it.
        e.step(snap(HOUR, 49, -100.0, screenOn = false, up = 6 * MIN, counter = 1970.0), cfg)
        val s = e.session!!
        assertEquals(6 * MIN, s.awakeMs)
        assertEquals(54 * MIN, s.sleepMs)
        assertEquals(10.0, s.awakeMah, 0.01)
        assertEquals(20.0, s.sleepMah, 0.01)
        assertEquals(1.0, s.offPct, 1e-6)
    }

    @Test fun recoversSleepDrainFromLevelWithoutCounter() {
        val e = SessionEngine()
        val cfg = MeasureConfig(capacityMah = 4000.0)
        e.step(snap(0, 50, -100.0, screenOn = false), cfg)
        e.step(snap(4 * HOUR, 48, -100.0, screenOn = false, up = 6 * MIN), cfg)
        // Two percent of 4000 mAh, minus the 10 mAh seen while awake.
        assertEquals(70.0, e.session!!.sleepMah, 0.01)
    }

    @Test fun plugAndUnplugStartNewSessions() {
        val e = SessionEngine()
        val cfg = MeasureConfig()
        assertTrue(e.step(snap(0, 50, -300.0), cfg).started)
        val step = e.step(snap(MIN, 50, 1500.0, charging = true), cfg)
        assertTrue(step.started)
        assertFalse(step.closed!!.open)
        assertTrue(step.current.charging)
    }

    @Test fun keepsCountingAt100UntilCurrentStops() {
        val e = SessionEngine()
        val cfg = MeasureConfig(capacityMah = 4000.0)
        e.step(snap(0, 100, 600.0, charging = true), cfg)
        e.step(snap(30 * MIN, 100, 600.0, charging = true), cfg)
        assertNull(e.session!!.fullTime)
        assertEquals(300.0, e.session!!.onMah, 0.1)
        e.step(snap(31 * MIN, 100, 20.0, charging = true), cfg)
        assertNull(e.session!!.fullTime)
        e.step(snap(33 * MIN, 100, 20.0, charging = true), cfg)
        assertNotNull(e.session!!.fullTime)
        val mah = e.session!!.onMah
        e.step(snap(5 * HOUR, 100, 20.0, charging = true), cfg)
        assertEquals(mah, e.session!!.onMah, 0.0)
        assertEquals(33 * MIN, e.session!!.spanMs)
    }

    /** A Pixel 6 set to stop at 80 % sat there on the charger, reporting "not charging". */
    @Test fun waitingAtThePhonesOwnLimitIsNotChargingTime() {
        val e = SessionEngine()
        val cfg = MeasureConfig(capacityMah = 4000.0)
        for (m in 0..60) e.step(snap(m * MIN, 60 + m / 3, 800.0, charging = true, screenOn = false), cfg)
        for (h in 1..8) e.step(snap(h * HOUR + MIN, 80, 1.0, charging = true, screenOn = false).copy(paused = true), cfg)
        val s = e.session!!
        assertEquals(80, s.endLevel)
        assertTrue("${s.spanMs / MIN} min", s.spanMs in HOUR..HOUR + MIN)
        assertEquals(800.0, s.totalMah, 15.0)
        val desk = Chargers.compare(listOf(s.copy(charger = "Desk", open = false))).single()
        assertEquals(800.0, desk.avgMa, 25.0)
        // The phone tops itself up later: that part is charging again.
        e.step(snap(9 * HOUR, 80, 800.0, charging = true, screenOn = false), cfg)
        e.step(snap(9 * HOUR + 3 * MIN, 81, 800.0, charging = true, screenOn = false), cfg)
        assertEquals(81, e.session!!.endLevel)
        assertTrue(e.session!!.spanMs > s.spanMs)
    }

    @Test fun resumesAfterRestartAndMarksTheGap() {
        val e = SessionEngine()
        val cfg = MeasureConfig(capacityMah = 4000.0)
        val stored = Session(id = 7, charging = false, startTime = 1_700_000_000_000 - HOUR, endTime = 1_700_000_000_000, startLevel = 80, endLevel = 70)
        assertNull(e.resume(stored, snap(HOUR, 65, -200.0), null, cfg))
        val s = e.session!!
        assertEquals(7L, s.id)
        assertEquals(HOUR, s.gapMs)
        assertEquals(5.0, s.gapPct, 0.0)
        assertEquals(200.0, s.gapMah, 0.01)
        assertEquals(1, s.gaps)
    }

    @Test fun startsOverWhenTheLevelDoesNotFit() {
        val e = SessionEngine()
        val stored = Session(id = 7, charging = false, startTime = 1_700_000_000_000 - HOUR, endTime = 1_700_000_000_000, startLevel = 80, endLevel = 30)
        assertNotNull(e.resume(stored, snap(HOUR, 90, -200.0), null, MeasureConfig()))
        assertEquals(0L, e.session!!.id)
        assertEquals(90, e.session!!.startLevel)
    }

    @Test fun oneLowReadingDoesNotMeanFull() {
        val e = SessionEngine()
        val cfg = MeasureConfig(capacityMah = 4500.0)
        e.step(snap(0, 100, 700.0, charging = true), cfg)
        e.step(snap(MIN, 100, 60.0, charging = true), cfg)
        e.step(snap(2 * MIN, 100, 700.0, charging = true), cfg)
        e.step(snap(5 * MIN, 100, 60.0, charging = true), cfg)
        assertNull(e.session!!.fullTime)
    }

    @Test fun levelSaggingAfterFullDoesNotChangeTheResult() {
        val e = SessionEngine()
        val cfg = MeasureConfig(capacityMah = 4500.0)
        e.step(snap(0, 20, 1800.0, charging = true), cfg)
        for (m in 1..120) e.step(snap(m * MIN, minOf(100, 20 + m * 80 / 118), 1800.0, charging = true), cfg)
        for (m in 121..124) e.step(snap(m * MIN, 100, 10.0, charging = true), cfg)
        val capacity = Health.capacityOf(e.session!!)!!
        for (m in 125..400) e.step(snap(m * MIN, 95, 0.0, charging = true), cfg)
        assertEquals(100, e.session!!.endLevel)
        assertEquals(capacity, Health.capacityOf(e.session!!)!!, 0.0)
        // The same holds when the process restarts while the level sags.
        val again = SessionEngine()
        assertNull(again.resume(e.session!!, snap(420 * MIN, 95, 0.0, charging = true), null, cfg))
        assertEquals(100, again.session!!.endLevel)
    }

    @Test fun flickeringLevelCountsOnce() {
        val e = SessionEngine()
        val cfg = MeasureConfig(capacityMah = 4500.0)
        e.step(snap(0, 60, 1500.0, charging = true, screenOn = false), cfg)
        e.step(snap(30 * MIN, 80, 1500.0, charging = true, screenOn = false), cfg)
        for (i in 1..40) e.step(snap((30 + i) * MIN, if (i % 2 == 0) 80 else 79, 0.0, charging = true, screenOn = false), cfg)
        assertEquals(20.0, e.session!!.offPct, 1e-6)
    }

    @Test fun lastStretchBeforePluggingInIsKept() {
        val e = SessionEngine()
        val cfg = MeasureConfig(useCounter = true, capacityMah = 4000.0)
        e.step(snap(0, 50, -30.0, screenOn = false, counter = 2000.0), cfg)
        val closed = e.step(snap(HOUR, 49, 1500.0, charging = true, up = MIN, counter = 1960.0), cfg).closed!!
        assertEquals(40.0, closed.totalMah, 0.01)
        assertEquals(59 * MIN, closed.sleepMs)
        assertEquals(49, closed.endLevel)
        assertFalse(closed.open)
    }

    @Test fun clockChangeMovesTheSessionInsteadOfStretchingIt() {
        val e = SessionEngine()
        val cfg = MeasureConfig()
        e.step(snap(0, 50, -300.0), cfg)
        e.step(snap(10 * MIN, 49, -300.0), cfg)
        val year = 365 * 24 * HOUR
        val step = e.step(snap(20 * MIN, 48, -300.0).let { it.copy(wallMs = it.wallMs + year) }, cfg)
        assertEquals(year, step.clockShift)
        assertEquals(20 * MIN, e.session!!.spanMs)
    }

    @Test fun turningOnDualCellCorrectsTheRunningSession() {
        val e = SessionEngine()
        val cfg = MeasureConfig(useCounter = true, capacityMah = 4400.0)
        e.step(snap(0, 50, 1000.0, charging = true, counter = 1100.0), cfg)
        e.step(snap(HOUR, 60, 1000.0, charging = true, counter = 1320.0), cfg)
        e.rebase(snap(HOUR + 1000, 60, 2000.0, charging = true, counter = 2640.0), 2.0)
        e.step(snap(HOUR + 2000, 60, 2000.0, charging = true, counter = 2640.6), cfg)
        assertEquals(440.6, e.session!!.onMah, 0.01)
    }

    @Test fun sleepingThroughAChargeIsNotFilledWithTheDesignCapacity() {
        val e = SessionEngine()
        val cfg = MeasureConfig(capacityMah = 4500.0)
        e.step(snap(0, 10, 1500.0, charging = true, screenOn = false), cfg)
        for (i in 1..20) e.step(snap(i * 6 * MIN, 10 + i * 4, 1500.0, charging = true, screenOn = false, up = i * MIN), cfg)
        val s = e.session!!.copy(open = false)
        assertEquals(0.0, s.sleepMah, 0.0)
        assertEquals(Validity.GAP, Health.validity(s, HealthRules(4500.0, ignoreLow = false)))
    }

    @Test fun counterAloneCountsAsMeasured() {
        val e = SessionEngine()
        val cfg = MeasureConfig(useCounter = true, capacityMah = 4500.0)
        e.step(snap(0, 20, null, charging = true, counter = 900.0), cfg)
        e.step(snap(HOUR, 90, null, charging = true, counter = 4050.0), cfg)
        assertEquals(4500.0, Health.capacityOf(e.session!!)!!, 0.1)
    }

    @Test fun phoneWithoutCurrentSensorStillTracksPercent() {
        val e = SessionEngine()
        for (m in 0..60) e.step(snap(m * MIN, 80 - m / 6, null), MeasureConfig(capacityMah = 4000.0))
        val s = e.session!!
        assertFalse(s.measured)
        assertEquals(10.0, s.onPct, 1e-6)
        assertNull(Health.capacityOf(s))
    }
}

class HealthTest {
    private val rules = HealthRules(designMah = 5000.0)

    @Test fun oneOddChargeHardlyMovesTheEstimate() {
        val list = (0..9).map { charge(5, 100, if (it == 8) 5400.0 else 4500.0, it) }
        val h = Health.summarize(list, rules)
        // A plain average would say 4590.
        assertEquals(4500.0, h.capacityMah!!, 60.0)
        assertEquals(10, h.sessionsUsed)
        assertTrue(4500.0 in h.lowMah!!..h.highMah!!)
    }

    @Test fun learnsWhatEachPercentIsWorth() {
        // The top quarter of the scale holds more charge per percent, as on a Pixel 6 with its bent percentage.
        fun s(day: Int, from: Int, to: Int): Session {
            val steps = (from until to).map { if (it < 75) 36.0 else 46.0 }
            return charge(from, to, 4000.0, day).copy(
                onMah = steps.sum(), edgeLevel0 = from, edgeMah0 = 0.0, edgeLevel1 = to, edgeMah1 = steps.sum(), steps = steps.joinToString(",") { (it * 10).toInt().toString() },
            )
        }
        val truth = 75 * 36.0 + 25 * 46.0
        val list = listOf(s(0, 40, 90), s(1, 76, 98), s(2, 50, 95), s(3, 30, 72))
        assertEquals(4600.0, Health.capacityOf(list[1])!!, 1.0)
        assertEquals(3600.0, Health.capacityOf(list[3])!!, 1.0)
        val h = Health.summarize(list, rules)
        assertEquals(truth, h.capacityMah!!, truth * 0.01)
        h.points.forEach { assertEquals(truth, it.capacityMah, truth * 0.02) }
    }

    /** Recorded on a real Pixel 6 whose fuel gauge had learned 3942 mAh; the app had seen only this much of it. */
    @Test fun firstReadingOfARealPhoneIsHonestAboutItsError() {
        val steps = listOf(32.0, 36.0, 42.0)
        val s = charge(76, 79, 4614.0).copy(
            onMah = steps.sum(), counted = true, edgeLevel0 = 76, edgeMah0 = 0.0, edgeLevel1 = 79, edgeMah1 = steps.sum(), edgeCounter = 2952.0, tempMsSum = 32.0 * HOUR,
        )
        val r = Health.reading(s, HealthRules(4614.0), absolute = true)!!
        assertEquals(Method.LEVEL, r.method)
        assertTrue("${r.capacityMah} ± ${r.sigma}", abs(r.capacityMah / 3942.0 - 1) < r.sigma)
    }

    @Test fun oldReadingsFade() {
        val list = (0..4).map { charge(5, 100, 4800.0, it) } + (300..304).map { charge(5, 100, 4300.0, it) }
        assertEquals(4300.0, Health.summarize(list, rules).capacityMah!!, 45.0)
    }

    @Test fun fullChargeReadsTheCounterDirectly() {
        // Three sessions with a counter that starts at zero, as on a Pixel 6. The last one only tops up 80 to 100 %.
        fun s(day: Int, from: Int, to: Int, charging: Boolean, full: Boolean = false) = charge(from, to, 4000.0, day).copy(
            charging = charging, counted = true, edgeLevel0 = from, edgeMah0 = 0.0, edgeLevel1 = to, edgeMah1 = abs(to - from) * 40.0,
            edgeCounter = (if (charging) to else to + 1) * 40.0, fullTime = if (full) 1 else null, fullCounter = if (full) 3990.0 else null,
        )
        val list = listOf(s(0, 20, 70, true), s(1, 70, 30, false), s(2, 80, 100, true, full = true))
        assertTrue(Health.counterIsAbsolute(list, 5000.0))
        val r = Health.reading(list.last(), rules, true)!!
        assertEquals(Method.FULL, r.method)
        assertEquals(3990.0, r.capacityMah, 0.0)
        assertTrue(r.sigma < 0.03)
        // A counter that started at some arbitrary value must not be taken for the contents.
        assertFalse(Health.counterIsAbsolute(list.map { it.copy(edgeCounter = it.edgeCounter!! + 3000) }, 5000.0))
    }

    @Test fun shortChargesGiveAProvisionalRange() {
        val h = Health.summarize(listOf(charge(40, 65, 4600.0)), rules)
        assertTrue(h.provisional)
        assertEquals(com.riyadm.BattNavo.core.Confidence.LOW, h.confidence)
        assertTrue(h.lowMah!! < 4600 && h.highMah!! > 4600)
        assertNull(h.trend)
    }

    @Test fun rejectsOutliersAndExcluded() {
        assertEquals(Validity.OUTLIER_HIGH, Health.validity(charge(10, 90, 7000.0), rules))
        assertEquals(Validity.OUTLIER_LOW, Health.validity(charge(10, 90, 2000.0), rules))
        assertEquals(Validity.VALID, Health.validity(charge(10, 90, 7000.0), rules.copy(ignoreHigh = false)))
        assertEquals(Validity.EXCLUDED, Health.validity(charge(10, 90, 4500.0).copy(excluded = true), rules))
        assertEquals(Validity.TOO_SHORT, Health.validity(charge(80, 90, 4500.0), rules))
    }

    @Test fun trendFindsLoss() {
        val list = (0..10).map { charge(10, 90, 4800.0 - it * 10, it * 30) }
        val t = Health.summarize(list, rules).trend!!
        assertEquals(-10.0 / 30 * 365.25, t.perYear, 0.1)
        assertTrue(t.certain)
        // Pure noise, and a battery that seems to heal, are not a trend.
        assertFalse(Health.summarize((0..10).map { charge(10, 90, 4500.0 + if (it % 2 == 0) 60 else -60, it * 30) }, rules).trend!!.certain)
        assertFalse(Health.summarize((0..10).map { charge(10, 90, 4300.0 + it * 10, it * 30) }, rules).trend!!.certain)
        assertNull(Health.summarize(list.take(3), rules).trend)
    }

    @Test fun suspectsDualCell() {
        val half = listOf(charge(20, 90, 2400.0, 0), charge(20, 90, 2450.0, 1))
        assertTrue(Health.looksDualCell(half, 5000.0, false))
        assertFalse(Health.looksDualCell(half, 5000.0, true))
        assertFalse(Health.looksDualCell(half, 2600.0, false))
    }

    @Test fun nothingMeasuredMeansNoClaim() {
        val h = Health.summarize(emptyList(), rules)
        assertNull(h.capacityMah)
        assertNull(h.percent)
    }
}

class CycleTest {
    private val day = 24 * HOUR
    private val t0 = 1_700_000_000_000

    /** [n] days of using and refilling half of a 5000 mAh battery. */
    private fun days(n: Int) = (0 until n).flatMap { d ->
        listOf(
            charge(50, 100, 5000.0).copy(id = d * 2L, startTime = t0 + d * day, endTime = t0 + d * day + HOUR),
            charge(50, 100, 5000.0).copy(id = d * 2L + 1, charging = false, startLevel = 100, endLevel = 50, startTime = t0 + d * day + 2 * HOUR, endTime = t0 + d * day + 20 * HOUR),
        )
    }

    @Test fun twoHalvesMakeOneCycle() {
        assertEquals(1.0, Cycles.equivalent(days(2), 5000.0), 1e-9)
        // The rated capacity counts: a worn battery moves less charge per full charge.
        assertEquals(0.8, Cycles.equivalent(days(2).map { it.copy(onMah = it.onMah * 0.8) }, 5000.0), 1e-9)
        // Without a sensor the percentage has to do.
        assertEquals(1.0, Cycles.equivalent(days(2).map { it.copy(measured = false) }, 5000.0), 1e-9)
    }

    @Test fun phoneCountWinsUnlessTheBatteryIsNew() {
        val list = days(20)
        val now = t0 + 20 * day
        val a = Cycles.report(list, 5000.0, 609, 0, 0, now)
        assertEquals(CycleSource.PHONE, a.source)
        assertEquals(609.0, a.total!!, 0.0)
        assertEquals(10.0, a.seen, 1e-9)
        assertEquals(0.5, a.perDay!!, 0.01)
        val b = Cycles.report(list, 5000.0, 609, 0, t0 + 10 * day, now)
        assertEquals(CycleSource.ESTIMATE, b.source)
        assertEquals(5.0, b.total!!, 0.1)
    }

    @Test fun estimatesTheYearsBeforeInstallation() {
        val r = Cycles.report(days(20), 5000.0, null, t0 - 400 * day, 0, t0 + 20 * day)
        assertEquals(CycleSource.ESTIMATE, r.source)
        assertEquals(210.0, r.total!!, 2.0)
        assertEquals(CycleSource.NONE, Cycles.report(days(20), 5000.0, null, 0, 0, t0 + 20 * day).source)
        assertEquals(CycleSource.NONE, Cycles.report(days(2), 5000.0, null, t0 - 400 * day, 0, t0 + 2 * day).source)
        assertNull(Cycles.report(emptyList(), 5000.0, null, 0, 0, t0).perDay)
    }
}

class PredictorTest {
    private fun use(onH: Double, onPct: Double, offH: Double, offPct: Double) = Session(
        charging = false, startTime = 0, endTime = 1, startLevel = 100, endLevel = 0, onMs = (onH * HOUR).toLong(), onPct = onPct,
        sleepMs = (offH * HOUR).toLong(), sleepPct = offPct, measured = true, onMah = onPct * 45, sleepMah = offPct * 45,
    )

    @Test fun enoughDataOverridesThePrior() {
        val p = Predictor.profile(List(7) { use(5.0, 50.0, 15.0, 15.0) })
        assertEquals(10.0, p.onPctH, 0.1)
        assertEquals(1.0, p.offPctH, 0.05)
        assertFalse(p.rough)
        assertEquals(10.0, p.remainingMs(100, p.onPctH) / HOUR.toDouble(), 0.2)
    }

    @Test fun noDataStillGivesSaneNumbers() {
        val p = Predictor.profile(emptyList())
        assertTrue(p.rough)
        assertTrue(p.mixedPctH in 1.0..12.0)
        assertNull(p.onMa)
    }

    @Test fun chargingSlowsNearTheTop() {
        val low = Predictor.chargeMs(20, 80, 60.0)!!
        assertEquals(HOUR.toDouble(), low.toDouble(), 1000.0)
        val top = Predictor.chargeMs(80, 100, 60.0)!!
        assertTrue(top > 20 * MIN * 1.3)
        assertNull(Predictor.chargeMs(20, 80, null))
        assertEquals(0L, Predictor.chargeMs(90, 80, 60.0))
    }
}

class CalibrationTest {
    private fun feed(vararg v: Long) = v.mapIndexed { i, x -> i * 500L to x }

    @Test fun microampsWithStandardSign() {
        val c = Calibrator.analyse(feed(-410_000, -395_000, -402_000, -430_000))!!
        assertEquals(CurrentUnit.MICROAMP, c.unit)
        assertEquals(CurrentSign.STANDARD, c.sign)
        assertEquals(402.0, c.medianMa, 10.0)
    }

    @Test fun milliampsWithReversedSign() {
        val c = Calibrator.analyse(feed(410, 395, 402, 430))!!
        assertEquals(CurrentUnit.MILLIAMP, c.unit)
        assertEquals(CurrentSign.REVERSED, c.sign)
    }

    @Test fun guessOnTheChargerPointsIntoTheBattery() {
        assertEquals(CurrentSign.STANDARD, Calibrator.analyse(feed(900_000, 910_000, 905_000), discharging = false)!!.sign)
        assertEquals(CurrentSign.REVERSED, Calibrator.analyse(feed(-900_000, -910_000, -905_000), discharging = false)!!.sign)
    }

    @Test fun unsignedSensorFollowsTheCharger() {
        val u = CurrentUnit.MICROAMP
        assertEquals(900.0, calibrated(900_000, u, CurrentSign.UNSIGNED, 1, true), 0.0)
        assertEquals(-900.0, calibrated(900_000, u, CurrentSign.UNSIGNED, 1, false), 0.0)
        assertEquals(-1800.0, calibrated(900_000, u, CurrentSign.REVERSED, 2, true), 0.0)
    }

    @Test fun directionFollowsTheEvidence() {
        assertEquals(CurrentSign.STANDARD, Calibrator.signFrom(-1, 1))
        assertEquals(CurrentSign.REVERSED, Calibrator.signFrom(1, -1))
        assertEquals(CurrentSign.UNSIGNED, Calibrator.signFrom(1, 1))
        assertEquals(CurrentSign.UNSIGNED, Calibrator.signFrom(-1, -1))
        assertEquals(CurrentSign.REVERSED, Calibrator.signFrom(1, 0))
        assertEquals(CurrentSign.STANDARD, Calibrator.signFrom(0, 1))
    }

    @Test fun idleNightDoesNotDiscreditTheCounter() {
        val p = CounterProbe()
        var r: Boolean? = null
        for (i in 0..40) r = r ?: p.feed(3000.0 - i * 2.0, 2.0, 4500.0)
        assertNull(r)
        p.skip(2800.0)
        for (i in 1..60) r = r ?: p.feed(2800.0 - i * 2.0, 2.0, 4500.0)
        assertEquals(true, r)
    }

    @Test fun zerosMeanNoSensor() = assertNull(Calibrator.analyse(feed(0, 0, 0, 0, 0)))

    @Test fun trustsFineCounter() {
        val p = CounterProbe()
        var r: Boolean? = null
        for (i in 0..200) r = p.feed(3000.0 - i * 2.0, 2.0, 4500.0) ?: r
        assertEquals(true, r)
    }

    @Test fun distrustsCounterDerivedFromPercent() {
        val p = CounterProbe()
        var r: Boolean? = null
        for (i in 0..400) r = r ?: p.feed(3000.0 - (i / 22) * 45.0, 2.0, 4500.0)
        assertEquals(false, r)
    }

    @Test fun distrustsStuckCounter() {
        val p = CounterProbe()
        var r: Boolean? = null
        for (i in 0..200) r = r ?: p.feed(3000.0, 2.0, 4500.0)
        assertEquals(false, r)
    }
}

class AlertTest {
    private val c = AlertConfig(target = 80, fullOn = true, lowOn = true, low = 20, hotC = 43)

    private fun AlertEngine.at(s: Snapshot, full: Boolean = false, idle: Double? = null, cfg: AlertConfig = c) = evaluate(s, full, idle, 0.8, cfg)

    @Test fun targetFiresOnceAndRearmsAfterUnplug() {
        val e = AlertEngine()
        assertTrue(e.at(snap(0, 79, 1500.0, true)).isEmpty())
        assertEquals(listOf(Alert.TARGET), e.at(snap(MIN, 80, 1500.0, true)))
        assertTrue(e.at(snap(2 * MIN, 81, 1500.0, true)).isEmpty())
        e.at(snap(3 * MIN, 81, -300.0))
        e.at(snap(4 * MIN, 81, -300.0))
        assertEquals(listOf(Alert.TARGET), e.at(snap(5 * MIN, 81, 1500.0, true)))
    }

    @Test fun hoveringAroundAChargeLimitAlertsOnce() {
        val e = AlertEngine()
        val fired = (0..60).sumOf { e.at(snap(it * MIN, if (it % 2 == 0) 80 else 79, 100.0, true)).size }
        assertEquals(1, fired)
    }

    @Test fun loosePlugDoesNotAlertAgain() {
        val e = AlertEngine()
        e.at(snap(0, 80, 1500.0, true))
        e.at(snap(5_000, 80, -300.0))
        assertTrue(e.at(snap(8_000, 80, 1500.0, true)).isEmpty())
    }

    @Test fun stateSurvivesARestart() {
        val e = AlertEngine()
        e.at(snap(0, 80, 1500.0, true))
        val next = AlertEngine()
        next.restore(e.state, sameBoot = true)
        assertTrue(next.at(snap(MIN, 81, 1500.0, true)).isEmpty())
        val skipped = AlertEngine().apply { skipThisCharge() }
        val after = AlertEngine().apply { restore(skipped.state, sameBoot = false) }
        assertTrue(after.at(snap(MIN, 90, 1500.0, true)).isEmpty())
    }

    @Test fun targetFiresEvenWithAnOddCurrentReading() {
        assertEquals(listOf(Alert.TARGET), AlertEngine().at(snap(0, 80, -900.0, true)))
        assertEquals(listOf(Alert.TARGET), AlertEngine().at(snap(0, 80, null, true)))
    }

    @Test fun repeatsWhenAsked() {
        val e = AlertEngine()
        val r = c.copy(repeatMin = 5)
        assertEquals(1, e.at(snap(0, 80, 1500.0, true), cfg = r).size)
        assertEquals(0, e.at(snap(4 * MIN, 80, 1500.0, true), cfg = r).size)
        assertEquals(1, e.at(snap(5 * MIN, 81, 1500.0, true), cfg = r).size)
    }

    @Test fun skipLastsUntilUnplugged() {
        val e = AlertEngine()
        e.skipThisCharge()
        assertTrue(e.at(snap(0, 85, 1500.0, true)).isEmpty())
        e.at(snap(MIN, 85, -300.0))
        e.at(snap(2 * MIN, 85, -300.0))
        assertEquals(1, e.at(snap(3 * MIN, 85, 1500.0, true)).size)
    }

    @Test fun heatUsesHysteresis() {
        val e = AlertEngine()
        assertEquals(listOf(Alert.HOT), e.at(snap(0, 50, -300.0, temp = 43f)))
        assertTrue(e.at(snap(MIN, 50, -300.0, temp = 42f)).isEmpty())
        assertTrue(e.at(snap(2 * MIN, 50, -300.0, temp = 44f)).isEmpty())
        e.at(snap(3 * MIN, 50, -300.0, temp = 38f))
        assertEquals(listOf(Alert.HOT), e.at(snap(4 * MIN, 50, -300.0, temp = 43f)))
    }

    @Test fun lowAndDrain() {
        val e = AlertEngine()
        assertEquals(listOf(Alert.LOW), e.at(snap(0, 20, -300.0)))
        assertTrue(e.at(snap(MIN, 19, -300.0)).isEmpty())
        assertEquals(listOf(Alert.DRAIN), e.at(snap(2 * MIN, 18, -300.0), idle = 6.0))
        assertTrue(e.at(snap(3 * MIN, 18, -300.0), idle = 6.0).isEmpty())
        assertTrue(AlertEngine().at(snap(0, 60, -300.0), idle = 2.0).isEmpty())
    }

    @Test fun quietHoursWrapMidnight() {
        assertTrue(AlertEngine.inQuietHours(23 * 60 + 30, 23 * 60, 6 * 60))
        assertTrue(AlertEngine.inQuietHours(5 * 60, 23 * 60, 6 * 60))
        assertFalse(AlertEngine.inQuietHours(12 * 60, 23 * 60, 6 * 60))
        assertFalse(AlertEngine.inQuietHours(6 * 60, 23 * 60, 6 * 60))
        assertFalse(AlertEngine.inQuietHours(60, 60, 60))
    }
}

class ReportTest {
    private fun at(day: Int, hour: Int, min: Int = 0) = LocalDateTime.of(2026, 3, day, hour, min).toInstant(ZoneOffset.UTC).toEpochMilli()
    private fun sample(t: Long, level: Int, on: Boolean = false, charging: Boolean = false, sleep: Long = 0) =
        Sample(sessionId = 1, time = t, level = level, currentMa = -20.0, voltageMv = 3900, tempC = 25f, screenOn = on, charging = charging, sleepMs = sleep)

    @Test fun nightReportCoversTheQuietStretch() {
        val list = (0..8).map { sample(at(9, 23) + it * HOUR, 80 - it, sleep = if (it == 0) 0 else 54 * MIN) } + sample(at(10, 7, 5), 72, on = true)
        val n = Reports.night(list, at(10, 9), ZoneOffset.UTC)!!
        assertEquals(8, n.drop)
        assertEquals(1.0, n.pctPerHour, 0.01)
        assertEquals(0.9, n.sleepShare, 0.01)
    }

    @Test fun noNightReportWhileCharging() {
        assertNull(Reports.night((0..8).map { sample(at(9, 23) + it * HOUR, 80, charging = true) }, at(10, 9), ZoneOffset.UTC))
    }

    @Test fun idleRateNeedsAnHour() {
        val now = at(10, 12)
        assertNull(Reports.recentIdleRate(listOf(sample(now - 30 * MIN, 50), sample(now, 45)), now))
        assertEquals(5.0, Reports.recentIdleRate(listOf(sample(now - 2 * HOUR, 60, on = true), sample(now - HOUR, 50), sample(now, 45)), now)!!, 0.01)
    }

    @Test fun bucketsIncludeEmptyDays() {
        val s = charge(20, 80, 4500.0).copy(startTime = at(8, 10), endTime = at(8, 11))
        val b = Reports.buckets(listOf(s), Period.DAY, 5, at(10, 12), ZoneOffset.UTC)
        assertEquals(5, b.size)
        assertEquals(60.0, b[2].chargedPct, 0.0)
        assertEquals(0.0, b[4].chargedPct, 0.0)
        assertNull(b[4].efficiency)
    }

    @Test fun sessionsAreSplitAtMidnight() {
        val s = Session(charging = false, startTime = at(8, 18), endTime = at(9, 18), startLevel = 90, endLevel = 10, onMs = 8 * HOUR)
        val b = Reports.buckets(listOf(s), Period.DAY, 3, at(10, 12), ZoneOffset.UTC)
        assertEquals(20.0, b[0].usedPct, 0.01)
        assertEquals(60.0, b[1].usedPct, 0.01)
        assertEquals(6 * HOUR, b[1].screenOnMs)
    }

    @Test fun chargersAreRankedByPower() {
        fun c(name: String, mah: Double) = Session(
            charging = true, startTime = 0, endTime = HOUR, startLevel = 20, endLevel = 60, awakeMs = HOUR, awakeMah = mah, energyMwh = mah * 4, measured = true, charger = name,
        )
        val r = Chargers.compare(listOf(c("slow", 1000.0), c("fast", 3000.0), c("fast", 2000.0)))
        assertEquals(listOf("fast", "slow"), r.map { it.name })
        assertEquals(10.0, r[0].avgW, 0.01)
    }
}

class MiscTest {
    private val theirs = com.riyadm.BattNavo.data.Settings(designMah = 5000, dualCell = true, target = 85, currentUnit = CurrentUnit.MILLIAMP)
    private val mine = com.riyadm.BattNavo.data.Settings(designMah = 4500, currentUnit = CurrentUnit.MICROAMP, onboarded = true)

    @Test fun restoringFromAnotherPhoneKeepsThisPhonesSensor() {
        val other = theirs.withDeviceValuesOf(mine, samePhone = false)
        assertEquals(85, other.target)
        assertEquals(4500, other.designMah)
        assertFalse(other.dualCell)
        assertEquals(CurrentUnit.MICROAMP, other.currentUnit)
        val same = theirs.withDeviceValuesOf(mine, samePhone = true)
        assertTrue(same.dualCell && same.onboarded)
        assertEquals(5000, same.designMah)
    }

    @Test fun versions() {
        assertTrue(Versions.isNewer("v1.0.12", "1.0.9"))
        assertTrue(Versions.isNewer("1.1.0", "1.0.99"))
        assertFalse(Versions.isNewer("v1.0.9", "1.0.9"))
        assertFalse(Versions.isNewer("v1.0.8", "1.0.9"))
        assertFalse(Versions.isNewer("nightly", "1.0.9"))
        assertEquals(42, Versions.code("v1.0.42"))
    }

    @Test fun csvTextIsSafe() {
        assertEquals("\"Desk \"\"65 W\"\"\"", Backup.csvText("Desk \"65 W\""))
        assertEquals("\"'=1+1\"", Backup.csvText("=1+1"))
        assertEquals("", Backup.csvText(null))
    }
}

class FeatureTest {
    private val day = 24 * HOUR
    private val t0 = 1_700_000_000_000

    private fun use(start: Long, hours: Double, from: Int, to: Int, onH: Double, open: Boolean = false) = Session(
        id = start, charging = false, startTime = start, endTime = start + (hours * HOUR).toLong(), open = open, startLevel = from, endLevel = to,
        onMs = (onH * HOUR).toLong(), sleepMs = ((hours - onH) * HOUR).toLong(), onPct = (from - to) * 0.8, sleepPct = (from - to) * 0.2,
    )

    private fun fill(start: Long, from: Int, to: Int) = Session(id = start, charging = true, startTime = start, endTime = start + HOUR, open = false, startLevel = from, endLevel = to)

    @Test fun sinceFullIgnoresShortTopUps() {
        val list = listOf(
            fill(t0, 20, 100), use(t0 + HOUR, 5.0, 100, 70, 2.0), fill(t0 + 6 * HOUR, 70, 78), use(t0 + 7 * HOUR, 4.0, 78, 60, 1.5, open = true),
        )
        val s = Insights.sinceFull(list, 95, t0 + 11 * HOUR)!!
        assertEquals(100, s.level)
        assertEquals((3.5 * HOUR).toLong(), s.screenMs)
        assertEquals(48.0, s.usedPct, 0.0)
        assertEquals(8.0, s.addedPct, 0.0)
        assertEquals(10 * HOUR, s.elapsedMs)
        assertNull(Insights.sinceFull(list.drop(1), 95, t0 + 11 * HOUR))
        // Someone who always stops at 80 % still gets totals.
        assertNotNull(Insights.sinceFull(listOf(fill(t0, 20, 80)), 79, t0 + 2 * HOUR))
    }

    @Test fun screenTimePerFullBattery() {
        val r = Insights.rates(listOf(use(t0, 10.0, 90, 40, 4.0)))
        assertEquals((8.0 * HOUR).toLong(), r.screenPerFullMs)
        assertEquals(10.0, r.onPctH!!, 1e-9)
        assertNull(Insights.rates(listOf(use(t0, 1.0, 90, 88, 0.2))).onPctH)
    }

    @Test fun comparesTheWeeksAroundAnUpdate() {
        val u = OsUpdate(t0, "15 A", "16 B")
        val before = (1..6).map { use(t0 - it * day, 12.0, 90, 50, 4.0) }
        val after = (0..5).map { use(t0 + it * day + HOUR, 12.0, 90, 30, 4.0) }
        val c = Insights.compare(before + after, listOf(u), t0 + 7 * day)!!
        assertEquals(8.0, c.before.onPctH!!, 0.01)
        assertEquals(12.0, c.after.onPctH!!, 0.01)
        assertNull(Insights.compare(before, listOf(u), t0 + day))
        assertNull(Insights.compare(before + after, emptyList(), t0 + 7 * day))
    }

    @Test fun plugSwitchesOffAtTheLimitAndOnWhenLow() {
        fun at(min: Int, level: Int, charging: Boolean, off: Long = 0, on: Long = 0) = PlugRules.decide(snap(min * MIN, level, 0.0, charging), 80, 30, off, on)
        assertNull(at(0, 79, true))
        assertEquals(PlugCommand.OFF, at(0, 80, true))
        val sent = 1_000_000L
        assertNull(at(1, 80, true, off = sent))
        assertEquals("still charging, so try again", PlugCommand.OFF, at(4, 81, true, off = sent))
        assertNull(at(0, 31, false))
        assertEquals(PlugCommand.ON, at(0, 30, false))
        assertNull(at(5, 29, false, on = sent))
        assertEquals("times from before a reboot do not block", PlugCommand.OFF, at(0, 80, true, off = 99_000_000))
    }

    @Test fun plugNeverFlipsBackAndForth() {
        // "On" set above "off" by mistake: the plug still needs ten percent in between.
        assertNull(PlugRules.decide(snap(0, 60, -300.0), 60, 70, 0, 0))
        assertEquals(PlugCommand.ON, PlugRules.decide(snap(0, 50, -300.0), 60, 70, 0, 0))
        assertNull(PlugRules.decide(snap(0, 85, 900.0, true), 80, 30, 0, 0, skip = true))
    }

    @Test fun skipAskedForOnBatteryCoversTheNextCharge() {
        val e = AlertEngine()
        fun at(m: Int, charging: Boolean) = e.evaluate(snap(m * MIN, 85, 1000.0, charging), false, null, 1.0, AlertConfig(target = 80))
        at(0, false)
        e.skipThisCharge()
        at(5, false)
        assertTrue(at(6, true).isEmpty())
        at(7, false)
        at(9, false)
        assertEquals(listOf(Alert.TARGET), at(10, true))
    }

    @Test fun drainAlertStaysUntilCharging() {
        val e = AlertEngine()
        fun at(m: Int, on: Boolean, charging: Boolean = false) = e.evaluate(snap(m * MIN, 50, -300.0, charging, screenOn = on), false, if (on || charging) null else 9.0, 1.0, AlertConfig())
        assertEquals(listOf(Alert.DRAIN), at(0, false))
        at(1, true)
        assertFalse(Alert.DRAIN in e.resolved)
        at(2, true, charging = true)
        assertTrue(Alert.DRAIN in e.resolved)
    }

    @Test fun homeAddressesAreRecognised() {
        listOf("http://192.168.1.20/x", "http://10.0.0.5", "http://172.20.1.1/", "http://user:p@shelly.local/", "http://homeassistant:8123/api", "http://[fe80::1]/").forEach { assertTrue(it, SmartPlug.isPrivate(it)) }
        listOf("https://hooks.example.com/abc", "http://8.8.8.8/", "http://172.40.1.1/").forEach { assertFalse(it, SmartPlug.isPrivate(it)) }
    }

    @Test fun plugAddressesAreChecked() {
        assertTrue(SmartPlug.valid("http://192.168.1.20/relay/0?turn=off"))
        assertTrue(SmartPlug.valid("https://user:pass@home.example/hook"))
        assertTrue(SmartPlug.valid(""))
        assertFalse(SmartPlug.valid("192.168.1.20"))
        assertFalse(SmartPlug.valid("file:///data/x"))
        assertFalse(SmartPlug.valid("http://"))
    }

    @Test fun newBatteryStartsHealthOver() {
        val old = (0..5).map { charge(10, 90, 3500.0, it) }
        val new = (10..12).map { charge(10, 90, 4950.0, it) }
        val rules = HealthRules(5000.0, since = new.first().startTime)
        val h = Health.summarize(old + new, rules)
        assertEquals(3, h.sessionsUsed)
        assertEquals(4950.0, h.capacityMah!!, 0.1)
        assertEquals(Validity.OLD_BATTERY, Health.validity(old[0], rules))
    }

    @Test fun snoozeRingsAgainOnceWhenDue() {
        val e = AlertEngine()
        val c = AlertConfig(target = 80, repeatMin = 2)
        fun at(m: Int, charging: Boolean = true) = e.evaluate(snap(m * MIN, 85, 1000.0, charging), false, null, 1.0, c)
        assertEquals(listOf(Alert.TARGET), at(0))
        e.snooze(1_000_000, 10)
        assertTrue((1..9).all { at(it).isEmpty() })
        assertEquals(listOf(Alert.TARGET), at(10))
    }

    @Test fun coldAlertAndResolvedAlerts() {
        val e = AlertEngine()
        val c = AlertConfig(coldOn = true, coldC = 5, lowOn = true, low = 20)
        fun at(m: Int, temp: Float, level: Int = 50, charging: Boolean = false) = e.evaluate(snap(m * MIN, level, -300.0, charging, temp = temp), false, null, 1.0, c)
        assertEquals(listOf(Alert.COLD), at(0, 4f))
        assertTrue(at(1, 6f).isEmpty())
        assertFalse(Alert.COLD in e.resolved)
        at(2, 9f)
        assertTrue(Alert.COLD in e.resolved)
        assertEquals(listOf(Alert.LOW), at(3, 20f, level = 20))
        at(4, 20f, level = 20, charging = true)
        assertTrue(Alert.LOW in e.resolved)
    }

    @Test fun readsSystemStatistics() {
        val s = javaClass.getResourceAsStream("/batterystats.txt")!!.bufferedReader().useLines { l -> BatteryStatsParser.parse(l) { listOf("uid$it") } }!!
        assertEquals(134_997L, s.batteryMs)
        assertEquals(3000.0, s.learnedMah!!, 0.0)
        val top = s.wakelocks.first()
        assertEquals(10077, top.uid)
        assertEquals("name: with (odd) parts", top.name)
        assertEquals(93_784_005L, top.ms)
        assertEquals(12, top.count)
        val collector = s.wakelocks[1]
        assertEquals("CollectionLib-SigCollector", collector.name)
        assertEquals(10143, collector.uid)
        assertEquals(9_560L, collector.ms)
        assertEquals("emulator_wake_lock", s.kernel.first().name)
        assertEquals(38_614L, s.kernel.first().ms)
        assertTrue(s.apps.any { it.mah > 0 })
        assertEquals(39, s.apps.first { it.uid == 10143 }.alarms)
        assertEquals(3, s.apps.first { it.uid == 1000 }.alarms)
        // Per-app sections repeat their wakelocks without a uid; those must not be counted again.
        assertEquals(27L, s.apps.first { it.uid == 1000 }.awakeMs)
        assertNull(BatteryStatsParser.parse(sequenceOf("Permission Denial: can't dump BatteryStatsService")) { emptyList() })
    }

    @Test fun parsesUidsAndDurations() {
        assertEquals(10143, BatteryStatsParser.uid("u0a143"))
        assertEquals(1010143, BatteryStatsParser.uid("u10a143"))
        assertEquals(1000, BatteryStatsParser.uid("1000"))
        assertNull(BatteryStatsParser.uid("u0i12"))
        assertEquals(3_723_004L, BatteryStatsParser.duration("1h 2m 3s 4ms"))
    }
}

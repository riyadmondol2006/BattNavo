package com.riyadm.BattNavo.monitor

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.provider.Settings as SystemSettings
import androidx.core.content.edit
import com.riyadm.BattNavo.App
import com.riyadm.BattNavo.BuildConfig
import com.riyadm.BattNavo.core.Alert
import com.riyadm.BattNavo.core.AlertEngine
import com.riyadm.BattNavo.core.AlertState
import com.riyadm.BattNavo.core.Calibrator
import com.riyadm.BattNavo.core.CounterProbe
import com.riyadm.BattNavo.core.CurrentSign
import com.riyadm.BattNavo.core.CurrentUnit
import com.riyadm.BattNavo.core.Gap
import com.riyadm.BattNavo.core.Health
import com.riyadm.BattNavo.core.HealthSummary
import com.riyadm.BattNavo.core.MeasureConfig
import com.riyadm.BattNavo.core.OsUpdate
import com.riyadm.BattNavo.core.Predictor
import com.riyadm.BattNavo.core.Reports
import com.riyadm.BattNavo.core.Sample
import com.riyadm.BattNavo.core.Session
import com.riyadm.BattNavo.core.SessionEngine
import com.riyadm.BattNavo.core.Snapshot
import com.riyadm.BattNavo.core.UsageProfile
import com.riyadm.BattNavo.data.AppJson
import com.riyadm.BattNavo.data.MeasureMode
import com.riyadm.BattNavo.data.Settings
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

data class Live(
    val now: Snapshot,
    val session: Session,
    /** Current averaged over roughly half a minute. */
    val smoothMa: Double?,
    val profile: UsageProfile,
    val capacityMah: Double,
    val systemChargeMs: Long?,
    /** Plugged in, but the phone has stopped charging before the battery is full. */
    val held: Boolean = false,
) {
    val full get() = session.fullTime != null
}

data class TracePoint(val time: Long, val ma: Double?, val watts: Double?, val tempC: Float, val mv: Int)

/** Runs the measuring loop. One instance per process, driven by [MonitorService]. */
class Monitor(private val app: App) {
    private val engine = SessionEngine()
    private val alerts = AlertEngine()
    private var savedAlerts = AlertState()
    private var closing = false
    /** Current is unreliable for a moment after plugging or unplugging. */
    private var settledAt = 0L
    private var smoothRaw: Double? = null
    private var sensor: Triple<CurrentUnit?, CurrentSign, Boolean>? = null
    private var clockTrusted = true
    private var stalledSince = 0L
    private var pausedSince = 0L
    private val apps = AppUsageTracker(app)
    private var probe = CounterProbe()
    private val mutex = Mutex()
    private val kick = Channel<Unit>(Channel.CONFLATED)
    private val state = app.getSharedPreferences("monitor", Context.MODE_PRIVATE)

    private val _live = MutableStateFlow<Live?>(null)
    val live: StateFlow<Live?> = _live.asStateFlow()
    private val _trace = MutableStateFlow<List<TracePoint>>(emptyList())
    val trace: StateFlow<List<TracePoint>> = _trace.asStateFlow()

    /** True while the app is on screen: sample every second. */
    @Volatile var watching = false
        set(value) {
            field = value
            if (value) poke()
        }
    @Volatile var running = false
        private set

    private var smooth: Double? = null
    private var profile: UsageProfile = Predictor.profile(emptyList())
    private var profileAt = 0L
    private var capacity = 0.0
    private var lastSaved = 0L
    private var lastSample = 0L
    private var lastSampleLevel = -1
    private var pendingSleep = 0L
    private var idleRate: Double? = null
    private var idleAt = 0L
    private var systemMs: Long? = null
    private var systemAt = 0L

    fun poke() { kick.trySend(Unit) }
    fun skipAlarmThisCharge() {
        app.scope.launch {
            mutex.withLock {
                loadAlerts()
                alerts.skipThisCharge()
                saveAlerts()
            }
        }
    }

    fun snoozeAlarm(minutes: Int) {
        app.scope.launch {
            mutex.withLock {
                loadAlerts()
                alerts.snooze(android.os.SystemClock.elapsedRealtime(), minutes)
                saveAlerts()
            }
        }
    }

    val resolvedAlerts get() = alerts.resolved

    private var alertsLoaded = false

    /** A button on a notification can start the process before the monitor runs, so both paths load first. */
    private fun loadAlerts() {
        if (alertsLoaded) return
        alertsLoaded = true
        runCatching { AppJson.decodeFromString(AlertState.serializer(), state.getString(KEY_ALERTS, null) ?: "{}") }.onSuccess {
            alerts.restore(it, state.getInt(KEY_BOOT, -1) == bootCount())
            savedAlerts = alerts.state
        }
    }

    /** True while the user wants this charge to go past the limit. */
    val skipping get() = alerts.state.skipTarget

    private fun saveAlerts() {
        if (alerts.state == savedAlerts) return
        savedAlerts = alerts.state
        state.edit { putString(KEY_ALERTS, AppJson.encodeToString(AlertState.serializer(), savedAlerts)) }
    }

    suspend fun run(onTick: suspend (Live, Settings, List<Alert>) -> Unit) {
        running = true
        closing = false
        try {
            restore()
            while (true) {
                val s = app.settings.data.first()
                val fired = mutex.withLock { if (closing) null else tick(s) } ?: break
                _live.value?.let { onTick(it, s, fired) }
                // Coroutine delays do not advance in deep sleep, so this never wakes the phone.
                withTimeoutOrNull(interval(s)) { kick.receive() }
            }
        } finally {
            running = false
            // Widgets and the tile must not keep showing the last reading as if it were live.
            _live.value = null
        }
    }

    private fun interval(s: Settings): Long {
        val snap = _live.value?.now
        return when {
            watching || s.overlayOn && snap?.screenOn == true -> 1_000
            snap == null || snap.screenOn -> 5_000
            snap.charging -> 10_000
            else -> 60_000
        }
    }

    private fun config(s: Settings) = MeasureConfig(s.useCounter, capacity)

    private suspend fun restore() = mutex.withLock {
        loadAlerts()
        val s = app.settings.data.first()
        ensureDeviceValues(s)
        val fresh = app.settings.data.first()
        refreshCapacity(fresh)
        val now = app.reader.read(fresh)
        val open = app.dao.openSessions()
        open.drop(1).forEach { app.dao.update(it.copy(open = false)) }
        val stored = open.firstOrNull() ?: return@withLock
        val boot = bootCount()
        val sameBoot = state.getInt(KEY_BOOT, -1) == boot
        val updated = state.getInt(KEY_VERSION, BuildConfig.VERSION_CODE) != BuildConfig.VERSION_CODE
        state.edit { putInt(KEY_VERSION, BuildConfig.VERSION_CODE) }
        val counter = if (sameBoot) state.getFloat(KEY_COUNTER, -1f).takeIf { it > 0 }?.toDouble() else null
        val closed = engine.resume(stored, now, counter, config(fresh))
        if (closed != null) {
            app.dao.update(closed)
            engine.attachId(app.dao.insert(engine.session!!))
        } else {
            app.dao.update(engine.session!!)
        }
        val silent = now.wallMs - stored.endTime
        if (silent > SessionEngine.MATERIAL_GAP) {
            val reason = if (!sameBoot) "restart" else if (updated) "update" else exitReason()
            app.dao.insert(Gap(start = stored.endTime, end = now.wallMs, reason = reason))
            Log.i("Monitor was not running for ${silent / 60_000} min ($reason)")
        }
    }

    /** Fills in what can be learned without asking: design capacity, sensor unit and direction. */
    private suspend fun ensureDeviceValues(s: Settings) {
        if (s.designMah == 0) {
            app.reader.designCapacity()?.let { c -> app.settings.updateData { it.copy(designMah = c) } }
        }
        if (s.osFingerprint != Build.FINGERPRINT) app.settings.updateData {
            val known = it.osFingerprint.isNotEmpty()
            it.copy(
                osFingerprint = Build.FINGERPRINT,
                osUpdates = if (known) (it.osUpdates + OsUpdate(System.currentTimeMillis(), build(it.osFingerprint), build(Build.FINGERPRINT))).takeLast(10) else it.osUpdates,
            )
        }
        if (s.calibratedSdk != 0 && s.calibratedSdk != Build.VERSION.SDK_INT) {
            Log.i("Android version changed, measuring the sensor again")
            app.settings.updateData { it.copy(currentUnit = null, counterTrusted = null, calibratedSdk = 0) }
        }
    }

    /** "15/AP4A.250105.002" out of brand/product/device:15/AP4A.250105.002/12701944:user/release-keys. */
    private fun build(fingerprint: String) = fingerprint.substringAfter(':').split('/').take(2).joinToString(" ")

    private val warmup = ArrayDeque<Pair<Long, Long>>()

    /** Background calibration, for people who skip the guided one. */
    private suspend fun autoCalibrate(s: Settings, snap: Snapshot) {
        if (s.currentUnit != null || s.sensorMissing || !snap.screenOn || snap.elapsedMs < settledAt) return
        val raw = snap.rawCurrent
        if (raw == null) { warmup.clear(); return }
        warmup.addLast(snap.elapsedMs to raw)
        if (warmup.size < 12) return
        // On the charger this is a first guess; checkSign confirms or corrects it with the next percent.
        val result = Calibrator.analyse(warmup.toList(), discharging = !snap.charging)
        val dead = result == null && warmup.size >= 60
        if (result == null && !dead) return
        warmup.clear()
        app.settings.updateData {
            it.copy(
                currentUnit = result?.unit, currentSign = result?.sign ?: CurrentSign.STANDARD, sensorUpdateMs = result?.updateMs,
                sensorMissing = result == null, calibratedSdk = Build.VERSION.SDK_INT,
                signDraining = if (snap.charging) 0 else rawSign(result?.sign), signCharging = if (snap.charging) -rawSign(result?.sign) else 0,
            )
        }
        Log.i("Sensor: ${result ?: "no current readings"}")
    }

    /** Sign of the raw reading while the battery drains. */
    private fun rawSign(s: CurrentSign?) = when (s) { CurrentSign.STANDARD -> -1; CurrentSign.REVERSED -> 1; else -> 0 }

    private suspend fun tick(s: Settings): List<Alert> {
        val prev = engine.last
        val now = app.reader.read(s)
        autoCalibrate(s, now)
        applySensorChange(s, now)
        val step = engine.step(now, config(s))
        if (step.clockShift != 0L) {
            Log.i("Clock moved by ${step.clockShift / 1000} s")
            app.dao.shiftSamples(step.current.id, step.clockShift)
            if (abs(step.clockShift) > 86_400_000L) clockTrusted = !clockTrusted
        }

        if (step.started) {
            step.closed?.let { finish(it, s) }
            val id = app.dao.insert(step.current)
            engine.attachId(id)
            smooth = null
            smoothRaw = null
            // The first session after a start is not a plug event, so there is nothing to settle.
            settledAt = if (step.closed != null) now.elapsedMs + SETTLE else 0
            warmup.clear()
            stalledSince = now.elapsedMs
            pausedSince = now.elapsedMs
            _trace.value = emptyList()
            probe = CounterProbe()
            lastSampleLevel = -1
            saveState(now)
            Log.i((if (now.charging) "Charging from " else "Unplugged at ") + "${now.level}%")
        }
        val session = engine.session!!

        if (prev != null && !step.started) {
            smooth = blend(smooth, now.currentMa, now.elapsedMs - prev.elapsedMs)
            if (now.elapsedMs >= settledAt) {
                smoothRaw = blend(smoothRaw, now.rawCurrent?.toDouble(), now.elapsedMs - prev.elapsedMs)
                checkSign(s, prev, now)
            }
            if (s.measure == MeasureMode.AUTO && s.counterTrusted == null && s.currentUnit != null) probeCounter(prev, now, s)
        }
        pendingSleep += step.sleepMs
        if (!now.charging && prev?.screenOn == true && !step.started) trackApps(s, session, prev, now, step.deltaMah)
        else apps.skipTo(now.wallMs)

        val levelMoved = now.level != lastSampleLevel
        val every = if (now.charging) 30_000L else if (now.screenOn) 60_000L else 300_000L
        if (levelMoved || now.elapsedMs - lastSample >= every || prev?.screenOn != now.screenOn) {
            app.dao.insert(
                Sample(
                    sessionId = session.id, time = now.wallMs, level = now.level, currentMa = now.currentMa, voltageMv = now.voltageMv,
                    tempC = now.tempC, screenOn = now.screenOn, charging = now.charging, sleepMs = pendingSleep,
                ),
            )
            pendingSleep = 0
            lastSample = now.elapsedMs
            lastSampleLevel = now.level
        }
        if (levelMoved || now.elapsedMs - lastSaved >= 30_000 || prev?.screenOn != now.screenOn) {
            app.dao.update(session)
            saveState(now)
            lastSaved = now.elapsedMs
        }
        if (levelMoved || now.elapsedMs - profileAt > 10 * 60_000 || profileAt == 0L) {
            profile = Predictor.profile(app.dao.dischargesSince(now.wallMs - WEEK))
            profileAt = now.elapsedMs
        }
        if (now.charging && (levelMoved || now.elapsedMs - systemAt > 30_000)) {
            systemMs = app.reader.systemChargeTime()
            systemAt = now.elapsedMs
        } else if (!now.charging) systemMs = null

        if (!now.screenOn && !now.charging && now.elapsedMs - idleAt > 10 * 60_000) {
            idleRate = Reports.recentIdleRate(app.dao.samplesSince(now.wallMs - 3 * 3_600_000L), now.wallMs)
            idleAt = now.elapsedMs
        } else if (now.screenOn || now.charging) idleRate = null

        _trace.value = (_trace.value + TracePoint(now.wallMs, now.currentMa, now.powerW, now.tempC, now.voltageMv)).takeLast(180)
        val idle = (smooth?.let { abs(it) } ?: Double.MAX_VALUE) < maxOf(80.0, capacity * 0.02)
        if (!now.charging || !idle || levelMoved) stalledSince = now.elapsedMs
        if (!now.paused) pausedSince = now.elapsedMs
        // Phones that do not report the pause are noticed once nothing has flowed for a long time.
        val still = now.elapsedMs - pausedSince >= PAUSE || now.elapsedMs - stalledSince > STALL
        val held = still && now.charging && now.level < 100 && session.fullTime == null
        _live.value = Live(now, session, smooth ?: now.currentMa, profile, capacity, systemMs, held)
        val fired = alerts.evaluate(now, session.fullTime != null, idleRate, profile.offPctH, s.alerts)
        saveAlerts()
        return fired
    }

    private fun blend(old: Double?, new: Double?, dt: Long): Double? {
        if (new == null) return old
        if (old == null) return new
        val a = (dt / 30_000.0).coerceIn(0.02, 1.0)
        return old + (new - old) * a
    }

    /** Learns the direction of the sensor from what the level really does. */
    private suspend fun checkSign(s: Settings, prev: Snapshot, now: Snapshot) {
        val raw = smoothRaw ?: return
        val change = now.level - prev.level
        val sign = if (raw < 0) -1 else 1
        val next = when {
            s.sensorByUser || s.currentUnit == null || abs(raw * s.currentUnit.toMa) < 20 -> return
            now.charging && change > 0 && s.signCharging != sign -> s.copy(signCharging = sign)
            !now.charging && change < 0 && s.signDraining != sign -> s.copy(signDraining = sign)
            else -> return
        }
        val found = Calibrator.signFrom(next.signDraining, next.signCharging)
        if (found != s.currentSign) Log.i("Sensor direction is $found")
        app.settings.updateData { it.copy(signDraining = next.signDraining, signCharging = next.signCharging, currentSign = found) }
        poke()
    }

    /** Corrects the running session when unit, direction or cell count changes under it. */
    private fun applySensorChange(s: Settings, now: Snapshot) {
        val before = sensor
        val after = Triple(s.currentUnit, s.currentSign, s.dualCell)
        sensor = after
        if (before == null || before == after) return
        val unit = if (before.first != null && after.first != null) after.first!!.toMa / before.first!!.toMa else 1.0
        val cells = if (before.third == after.third) 1.0 else if (after.third) 2.0 else 0.5
        engine.rebase(now, unit * cells)
        smooth = null
        smoothRaw = null
        probe = CounterProbe()
    }

    private suspend fun probeCounter(prev: Snapshot, now: Snapshot, s: Settings) {
        val awake = now.uptimeMs - prev.uptimeMs
        // Intervals with deep sleep in them would make the integrated current look too small.
        if (now.elapsedMs - prev.elapsedMs - awake > 1_500) return probe.skip(now.counterMah)
        val ma = prev.currentMa?.let { a -> now.currentMa?.let { b -> (a + b) / 2 } } ?: return
        val verdict = probe.feed(now.counterMah, ma * awake / 3_600_000.0, s.designMah.toDouble()) ?: return
        Log.i("Charge counter " + if (verdict) "is precise, using it" else "is too coarse, integrating current instead")
        app.settings.updateData { it.copy(counterTrusted = verdict) }
    }

    private suspend fun trackApps(s: Settings, session: Session, prev: Snapshot, now: Snapshot, mah: Double) {
        if (!s.trackApps || !apps.allowed()) return
        val usage = apps.drain(now.wallMs)
        val total = usage.values.sum()
        val span = (now.wallMs - prev.wallMs).coerceAtLeast(1)
        if (total <= 0) return
        usage.forEach { (pkg, ms) ->
            // Time without a known foreground app must not be charged to the ones we do know.
            app.dao.addUsage(session.id, pkg, ms, mah * ms / maxOf(total, span))
        }
    }

    private suspend fun finish(s: Session, settings: Settings) {
        val trivial = s.levelDelta == 0 && s.endTime - s.startTime < 60_000
        if (trivial) app.dao.remove(s.id) else app.dao.update(s)
        // With the date set far ahead, everything would look old enough to delete.
        if (clockTrusted) app.dao.pruneSamples(System.currentTimeMillis() - settings.keepSamplesDays * 86_400_000L)
        refreshCapacity(settings)
        if (settings.broadcasts && !trivial) broadcast(if (s.charging) "charge_ended" else "discharge_ended")
    }

    suspend fun refreshCapacity(s: Settings): HealthSummary {
        val h = Health.summarize(app.dao.allSessions(), s.rules)
        capacity = h.capacityMah?.takeIf { !h.provisional } ?: s.designMah.toDouble()
        return h
    }

    /** Goes through the engine because the running session would otherwise overwrite the name on its next save. */
    suspend fun setCharger(id: Long, name: String?) = mutex.withLock {
        if (engine.session?.id == id) engine.update { it.copy(charger = name) }
        app.dao.setCharger(id, name)
    }

    fun broadcast(event: String) {
        val l = _live.value ?: return
        app.sendBroadcast(
            Intent(ACTION_EVENT)
                .putExtra("event", event)
                .putExtra("level", l.now.level)
                .putExtra("charging", l.now.charging)
                .putExtra("current_ma", l.now.currentMa ?: 0.0)
                .putExtra("power_w", l.now.powerW ?: 0.0)
                .putExtra("temperature_c", l.now.tempC),
        )
    }

    /** Saves everything held in memory, for shutdown and for a clean stop. */
    suspend fun flush(close: Boolean) = mutex.withLock {
        val s = engine.session ?: return@withLock
        if (s.id != 0L) app.dao.update(if (close) s.copy(open = false) else s)
        engine.last?.let(::saveState)
        if (close) {
            closing = true
            engine.reset()
            poke()
        }
    }

    private fun saveState(now: Snapshot) {
        state.edit {
            putInt(KEY_BOOT, bootCount())
            putFloat(KEY_COUNTER, now.counterMah?.toFloat() ?: -1f)
        }
    }

    private fun bootCount() = SystemSettings.Global.getInt(app.contentResolver, SystemSettings.Global.BOOT_COUNT, 0)

    /** Why Android ended the previous process. "killed" is the only one worth bothering the user about. */
    private fun exitReason(): String {
        if (Build.VERSION.SDK_INT < 30) return "killed"
        val am = app.getSystemService(ActivityManager::class.java)
        val info = am.getHistoricalProcessExitReasons(app.packageName, 0, 1).firstOrNull() ?: return "killed"
        return when (info.reason) {
            ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_USER_STOPPED -> "user"
            ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_ANR -> "crash"
            ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "permission"
            else -> "killed"
        }
    }

    companion object {
        const val ACTION_EVENT = "com.riyadm.BattNavo.EVENT"
        private const val WEEK = 7 * 86_400_000L
        private const val KEY_BOOT = "boot"
        private const val KEY_COUNTER = "counter"
        private const val KEY_VERSION = "version"
        private const val KEY_ALERTS = "alerts"
        private const val SETTLE = 60_000L
        private const val STALL = 30 * 60_000L
        /** Chargers renegotiate now and then; a real pause lasts longer. */
        private const val PAUSE = 15_000L

        fun isUnrestricted(context: Context) = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
    }
}

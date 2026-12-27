package com.riyadm.BattNavo.ui

import android.app.Application
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.riyadm.BattNavo.App
import com.riyadm.BattNavo.core.Calibration
import com.riyadm.BattNavo.core.ChargerStats
import com.riyadm.BattNavo.core.ChargerTest
import com.riyadm.BattNavo.core.Chargers
import com.riyadm.BattNavo.core.CurrentSign
import com.riyadm.BattNavo.core.CycleReport
import com.riyadm.BattNavo.core.Cycles
import com.riyadm.BattNavo.core.Health
import com.riyadm.BattNavo.core.HealthSummary
import com.riyadm.BattNavo.core.NightReport
import com.riyadm.BattNavo.core.Reports
import com.riyadm.BattNavo.core.Session
import com.riyadm.BattNavo.data.Settings
import com.riyadm.BattNavo.monitor.Gadget
import com.riyadm.BattNavo.monitor.Gadgets
import com.riyadm.BattNavo.monitor.Log
import com.riyadm.BattNavo.monitor.MonitorService
import com.riyadm.BattNavo.monitor.SystemStatsReader
import com.riyadm.BattNavo.update.Release
import java.io.IOException
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException

const val TEST_SECONDS = 60

class MainViewModel(application: Application) : AndroidViewModel(application) {
    val app = application as App
    val settings: StateFlow<Settings?> = app.settings.data.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val live = app.monitor.live
    val trace = app.monitor.trace
    val update = app.updater.state
    val lastGap = app.dao.lastGap()

    val sessions: StateFlow<List<Session>?> = app.dao.sessions().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val rules = app.settings.data.map { it.rules to it.dualCell }.distinctUntilChanged()

    val health: StateFlow<HealthSummary?> = combine(app.dao.sessionsFlow(), rules) { all, (r, _) -> Health.summarize(all, r) }
        .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** When this battery went into service: what the user said, what the phone knows, or a guess. */
    fun inServiceSince(s: Settings): Long =
        if (s.inUseSince > 0) s.inUseSince else app.reader.facts(s.dualCell).firstUsed ?: app.reader.setUpAround() ?: 0

    val cycles: StateFlow<CycleReport?> = combine(app.dao.sessionsFlow(), app.settings.data, live.map { it?.now?.cycleCount }.distinctUntilChanged()) { all, s, count ->
        Cycles.report(all, s.designMah.toDouble(), count, inServiceSince(s), s.batterySince, System.currentTimeMillis())
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Capacity learned by the phone's own fuel gauge, available after the adb grants for background activity. */
    val gauge: Flow<Double?> = flow {
        val design = app.settings.data.first().designMah
        emit(SystemStatsReader.read(app)?.learnedMah?.takeIf { design == 0 || it / design in 0.3..1.3 })
    }.flowOn(Dispatchers.IO)

    val dualCellHint: Flow<Boolean> = combine(app.dao.chargesFlow(), rules) { c, (r, dual) -> Health.looksDualCell(c, r.designMah, dual) }

    val lastFull: Flow<Session?> = app.dao.chargesFlow().map(Health::lastFullCharge)

    val chargers: Flow<List<ChargerStats>> = app.dao.chargesFlow().map(Chargers::compare).flowOn(Dispatchers.Default)

    val night: Flow<NightReport?> = flow {
        val now = System.currentTimeMillis()
        emit(Reports.night(app.dao.samplesSince(now - 48 * 3_600_000L), now, ZoneId.systemDefault()))
    }.flowOn(Dispatchers.Default)

    /** Connected Bluetooth devices, checked while a screen shows them. */
    val gadgets: Flow<List<Gadget>> = flow {
        while (true) {
            emit(Gadgets.connected(app))
            delay(30_000)
        }
    }.flowOn(Dispatchers.IO)

    /** Rough capacity from the charge counter alone; it needs no charging, but is only as good as the shown percentage. */
    fun quickEstimate(s: Settings): Double? {
        val now = live.value?.now ?: return null
        val counter = now.counterMah ?: return null
        if (s.counterTrusted != true || now.level < 30) return null
        return (counter / now.level * 100).takeIf { s.designMah == 0 || it / s.designMah in 0.5..1.2 }
    }

    data class TestRun(val seconds: Int, val watts: List<Double>, val done: ChargerTest?)

    private val _test = MutableStateFlow<TestRun?>(null)
    val test = _test.asStateFlow()
    private var testJob: Job? = null

    /** Watches charging for a minute. Stops early when the charger is pulled. */
    fun runTest(name: String) {
        testJob?.cancel()
        testJob = viewModelScope.launch {
            val watts = mutableListOf<Double>()
            val ma = mutableListOf<Double>()
            _test.value = TestRun(0, emptyList(), null)
            for (second in 1..TEST_SECONDS) {
                delay(1_000)
                val now = live.value?.now
                if (now == null || !now.charging) {
                    _test.value = null
                    return@launch
                }
                now.powerW?.let(watts::add)
                now.currentMa?.let(ma::add)
                _test.value = TestRun(second, watts.toList(), null)
            }
            val now = live.value?.now
            if (watts.isEmpty() || now == null) {
                _test.value = null
                return@launch
            }
            val result = ChargerTest(time = System.currentTimeMillis(), name = name.trim(), avgW = watts.average(), peakW = watts.max(), avgMa = ma.average(), level = now.level, tempC = now.tempC)
            app.dao.insert(result)
            _test.value = TestRun(TEST_SECONDS, watts, result)
        }
    }

    fun deleteTest(id: Long) = viewModelScope.launch { app.dao.deleteTest(id) }

    fun edit(change: (Settings) -> Settings) {
        viewModelScope.launch {
            app.settings.updateData(change)
            app.monitor.poke()
        }
    }

    /** Changes that alter how readings are interpreted also change the working capacity. */
    fun editMeasurement(change: (Settings) -> Settings) {
        viewModelScope.launch {
            val s = app.settings.updateData(change)
            app.monitor.refreshCapacity(s)
            app.monitor.poke()
        }
    }

    fun startMonitoring() {
        viewModelScope.launch {
            app.settings.updateData { it.copy(monitorOn = true) }
            MonitorService.start(app)
        }
    }

    /** Stops everything until the user opens the app again. */
    fun exit(done: () -> Unit) {
        viewModelScope.launch {
            app.settings.updateData { it.copy(monitorOn = false) }
            app.monitor.flush(close = true)
            MonitorService.stop(app)
            done()
        }
    }

    fun saveCalibration(c: Calibration?) = editMeasurement {
        it.copy(
            currentUnit = c?.unit ?: it.currentUnit, currentSign = c?.sign ?: it.currentSign, sensorUpdateMs = c?.updateMs,
            sensorMissing = c == null, calibratedSdk = Build.VERSION.SDK_INT, counterTrusted = null, sensorByUser = false,
            signDraining = when (c?.sign) { CurrentSign.STANDARD -> -1; CurrentSign.REVERSED -> 1; else -> 0 }, signCharging = 0,
        )
    }

    fun setExcluded(id: Long, value: Boolean) = viewModelScope.launch { app.dao.setExcluded(id, value) }
    fun setCharger(id: Long, name: String?) = viewModelScope.launch { app.monitor.setCharger(id, name?.trim()?.ifEmpty { null }) }
    fun delete(id: Long) = viewModelScope.launch { app.dao.remove(id) }

    fun checkUpdate() = viewModelScope.launch { app.updater.check() }
    fun installUpdate(r: Release) = app.scope.launch { app.updater.install(r) }

    private fun fileJob(done: (Boolean) -> Unit, work: suspend () -> Unit) = viewModelScope.launch {
        val ok = try {
            work()
            true
        } catch (e: IOException) {
            Log.w("File operation failed", e); false
        } catch (e: SecurityException) {
            Log.w("File access denied", e); false
        } catch (e: SerializationException) {
            Log.w("Not a backup file", e); false
        }
        done(ok)
    }

    fun exportSessions(uri: Uri, done: (Boolean) -> Unit) = fileJob(done) { app.backup.exportSessionsCsv(uri, (settings.value?.designMah ?: 0).toDouble()) }
    fun exportSamples(uri: Uri, done: (Boolean) -> Unit) = fileJob(done) { app.backup.exportSamplesCsv(uri) }
    fun writeBackup(uri: Uri, done: (Boolean) -> Unit) = fileJob(done) {
        val s = settings.value ?: Settings()
        app.backup.write(uri, s, s.backupSamples)
    }

    fun restore(uri: Uri, done: (Boolean, Int) -> Unit) {
        var count = 0
        fileJob({ done(it, count) }) {
            val r = app.backup.restore(uri)
            count = r.sessions
            val s = app.settings.updateData { r.settings.withDeviceValuesOf(it, r.samePhone) }
            app.monitor.refreshCapacity(s)
        }
    }
}

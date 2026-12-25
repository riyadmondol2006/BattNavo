package com.riyadm.BattNavo.ui.screens

import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings as SystemSettings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.BattNavo.App
import com.riyadm.BattNavo.BuildConfig
import com.riyadm.BattNavo.R
import com.riyadm.BattNavo.core.Calibration
import com.riyadm.BattNavo.core.Calibrator
import com.riyadm.BattNavo.core.CurrentSign
import com.riyadm.BattNavo.core.CurrentUnit
import com.riyadm.BattNavo.data.BackupEvery
import com.riyadm.BattNavo.data.BackupWorker
import com.riyadm.BattNavo.data.Metric
import com.riyadm.BattNavo.data.Settings
import com.riyadm.BattNavo.overlay.Cpu
import com.riyadm.BattNavo.overlay.Overlay
import com.riyadm.BattNavo.ui.LocalFmt
import com.riyadm.BattNavo.ui.MainViewModel
import com.riyadm.BattNavo.ui.components.CardGrid
import com.riyadm.BattNavo.ui.components.DataTable
import com.riyadm.BattNavo.ui.components.Gap
import com.riyadm.BattNavo.ui.components.LinkRow
import com.riyadm.BattNavo.ui.components.Meter
import com.riyadm.BattNavo.ui.components.Muted
import com.riyadm.BattNavo.ui.components.Panel
import com.riyadm.BattNavo.ui.components.TextAction
import com.riyadm.BattNavo.ui.components.Screen
import com.riyadm.BattNavo.ui.components.Stat
import com.riyadm.BattNavo.ui.components.Stats
import com.riyadm.BattNavo.ui.components.SwitchRow
import com.riyadm.BattNavo.ui.components.TableRow
import com.riyadm.BattNavo.ui.components.card
import com.riyadm.BattNavo.ui.theme.Figures
import com.riyadm.BattNavo.ui.theme.LocalTones
import com.riyadm.BattNavo.update.UpdateError
import com.riyadm.BattNavo.update.UpdateState
import com.riyadm.BattNavo.update.Updater
import java.time.LocalDate
import kotlinx.coroutines.delay

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OverlayScreen(vm: MainViewModel, s: Settings, back: () -> Unit) {
    val context = LocalContext.current
    val f = LocalFmt.current
    val allowed = onResume { Overlay.allowed(context) }
    Screen(stringResource(R.string.overlay_title), back) { pad ->
        CardGrid(pad) {
            card("main") {
                Panel {
                    if (!allowed) {
                        Muted(stringResource(R.string.overlay_permission))
                        Gap(12.dp)
                        Button({ context.launchSafely(Intent(SystemSettings.ACTION_MANAGE_OVERLAY_PERMISSION, "package:${context.packageName}".toUri())) }) { Text(stringResource(R.string.grant_access)) }
                    } else {
                        SwitchRow(stringResource(R.string.overlay_show), s.overlayOn, { v -> vm.edit { it.copy(overlayOn = v) } }, stringResource(R.string.overlay_show_note))
                        SwitchRow(stringResource(R.string.overlay_lock), s.overlayLocked, { v -> vm.edit { it.copy(overlayLocked = v) } }, stringResource(R.string.overlay_lock_note), s.overlayOn)
                        SwitchRow(stringResource(R.string.edge_title), s.edgeLine, { v -> vm.edit { it.copy(edgeLine = v) } }, stringResource(R.string.edge_note))
                    }
                }
            }
            card("values") {
                Panel(stringResource(R.string.overlay_values)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            Metric.CURRENT to R.string.current, Metric.POWER to R.string.power, Metric.TEMPERATURE to R.string.temperature, Metric.VOLTAGE to R.string.voltage,
                            Metric.LEVEL to R.string.level, Metric.TIME_LEFT to R.string.metric_time, Metric.CPU to R.string.metric_cpu,
                        ).forEach { (m, label) ->
                            FilterChip(m in s.overlayMetrics, {
                                vm.edit { o ->
                                    val next = if (m in o.overlayMetrics) o.overlayMetrics - m else o.overlayMetrics + m
                                    if (next.isEmpty()) o else o.copy(overlayMetrics = next)
                                }
                            }, { Text(stringResource(label)) })
                        }
                    }
                }
            }
            card("look") {
                Panel(stringResource(R.string.set_look)) {
                    SliderRow(stringResource(R.string.overlay_size), s.overlayTextSp, 8..24, { f.num(it.toDouble()) }) { v -> vm.edit { it.copy(overlayTextSp = v) } }
                    SliderRow(stringResource(R.string.overlay_opacity), s.overlayOpacity, 0..100, { f.pct(it) }, 5) { v -> vm.edit { it.copy(overlayOpacity = v) } }
                    TextAction(stringResource(R.string.overlay_reset)) { vm.edit { it.copy(overlayX = 24, overlayY = 120) } }
                }
            }
            card("cpu") { CpuCard() }
        }
    }
}

@Composable
private fun CpuCard() {
    val f = LocalFmt.current
    var speeds by remember { mutableStateOf(Cpu.speeds()) }
    LaunchedEffect(Unit) { while (true) { delay(1_500); speeds = Cpu.speeds() } }
    Panel(stringResource(R.string.cpu_title), note = stringResource(R.string.cpu_note)) {
        if (speeds.isEmpty()) return@Panel Muted(stringResource(R.string.cpu_hidden))
        speeds.forEachIndexed { i, (now, max) ->
            Row(Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.cpu_core, i + 1), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.unit_mhz, f.num(now.toDouble())), style = Figures.row)
            }
            Meter(now / max.toFloat().coerceAtLeast(1f), LocalTones.current.sleep)
            Gap(8.dp)
        }
    }
}

@Composable
fun ChargersScreen(vm: MainViewModel, back: () -> Unit) {
    val f = LocalFmt.current
    val t = LocalTones.current
    val list by vm.chargers.collectAsStateWithLifecycle(emptyList())
    Screen(stringResource(R.string.chargers_title), back) { pad ->
        CardGrid(pad) {
            card("test", wide = true) { QuickTestCard(vm) }
            card("how", wide = true) { Panel(stringResource(R.string.chargers_how_title)) { Muted(stringResource(R.string.chargers_how)) } }
            val top = list.maxOfOrNull { it.avgW } ?: 1.0
            list.forEachIndexed { i, c ->
                card("c_${c.name}") {
                    Panel(c.name, note = pluralStringResource(R.plurals.charges, c.sessions, c.sessions)) {
                        Text(f.watts(c.avgW), style = Figures.large, color = if (i == 0) t.charge else MaterialTheme.colorScheme.onSurface)
                        Muted(stringResource(R.string.average_power))
                        Gap(8.dp)
                        Meter((c.avgW / top).toFloat(), t.charge)
                        Gap(12.dp)
                        Stats {
                            Stat(stringResource(R.string.current), f.ma(c.avgMa), style = Figures.small)
                            Stat(stringResource(R.string.peak_power), f.watts(c.peakW), style = Figures.small)
                            Stat(stringResource(R.string.temperature), f.temp(c.avgTempC), style = Figures.small)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun BatteryFactsScreen(vm: MainViewModel, s: Settings, go: (String) -> Unit, back: () -> Unit) {
    val f = LocalFmt.current
    val facts = onResume { vm.app.reader.facts(s.dualCell) }
    val live by vm.live.collectAsStateWithLifecycle()
    val sessions by vm.sessions.collectAsStateWithLifecycle()
    Screen(stringResource(R.string.facts_title), back) { pad ->
        CardGrid(pad) {
            card("system") {
                Panel(stringResource(R.string.facts_system), note = stringResource(R.string.facts_system_note)) {
                    val hidden = stringResource(R.string.facts_hidden)
                    DataTable(
                        listOf(
                            TableRow(stringResource(R.string.cycle_count), listOf(facts.cycleCount?.let { f.num(it.toDouble()) } ?: hidden)),
                            TableRow(stringResource(R.string.system_health), listOf(facts.healthPercent?.let { f.pct(it) } ?: hidden)),
                            TableRow(stringResource(R.string.condition), listOf(stringResource(condition(facts.healthCode)))),
                            TableRow(stringResource(R.string.manufactured), listOf(facts.manufactured?.let { f.date(it) } ?: hidden)),
                            TableRow(stringResource(R.string.first_used), listOf(facts.firstUsed?.let { f.date(it) } ?: hidden)),
                            TableRow(stringResource(R.string.technology), listOf(facts.technology ?: hidden)),
                            TableRow(stringResource(R.string.charge_now), listOf(facts.chargeCounterMah?.let { f.mah(it) } ?: hidden)),
                        ),
                    )
                }
            }
            if (facts.needsGrant) card("grant") {
                Panel(stringResource(R.string.grant_title)) {
                    Muted(stringResource(R.string.grant_text))
                    Gap(10.dp)
                    SelectionContainer {
                        Text("adb shell pm grant ${BuildConfig.APPLICATION_ID} android.permission.BATTERY_STATS", style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace))
                    }
                }
            }
            card("measured") {
                Panel(stringResource(R.string.facts_measured)) {
                    val charges = sessions.orEmpty().filter { it.charging }
                    val cycles = charges.sumOf { it.levelDelta.coerceAtLeast(0) } / 100.0
                    DataTable(
                        listOf(
                            TableRow(stringResource(R.string.design), listOf(f.mah(s.designMah.toDouble().takeIf { it > 0 }))),
                            TableRow(stringResource(R.string.voltage), listOf(live?.let { f.volts(it.now.voltageMv) } ?: "–")),
                            TableRow(stringResource(R.string.temperature), listOf(live?.let { f.temp(it.now.tempC) } ?: "–")),
                            TableRow(stringResource(R.string.cycles_seen), listOf(f.num(cycles, 1))),
                            TableRow(stringResource(R.string.raw_reading), listOf(live?.now?.rawCurrent?.toString() ?: "–")),
                        ),
                    )
                    TextAction(stringResource(R.string.calibrate_title)) { go("calibrate") }
                }
            }
            card("limit") {
                val context = LocalContext.current
                Panel(stringResource(R.string.limit_title)) {
                    Muted(stringResource(R.string.limit_text))
                    Gap(10.dp)
                    OutlinedButton({ context.launchSafely(Intent(Intent.ACTION_POWER_USAGE_SUMMARY)) }) { Text(stringResource(R.string.open_battery_settings)) }
                }
            }
        }
    }
}

private fun condition(code: Int) = when (code) {
    BatteryManager.BATTERY_HEALTH_GOOD -> R.string.cond_good
    BatteryManager.BATTERY_HEALTH_OVERHEAT -> R.string.cond_hot
    BatteryManager.BATTERY_HEALTH_DEAD -> R.string.cond_dead
    BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> R.string.cond_voltage
    BatteryManager.BATTERY_HEALTH_COLD -> R.string.cond_cold
    else -> R.string.cond_unknown
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UpdateScreen(vm: MainViewModel, s: Settings, back: () -> Unit) {
    val state by vm.update.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val f = LocalFmt.current
    LaunchedEffect(Unit) { if (vm.update.value is UpdateState.Idle || vm.update.value is UpdateState.Current) vm.checkUpdate() }
    Screen(stringResource(R.string.update_title), back) { pad ->
        CardGrid(pad) {
            card("state") {
                Panel(stringResource(R.string.version, BuildConfig.VERSION_NAME)) {
                    when (val u = state) {
                        UpdateState.Idle, UpdateState.Checking -> { Muted(stringResource(R.string.update_checking)); Gap(12.dp); LinearProgressIndicator(Modifier.fillMaxWidth()) }
                        UpdateState.Current -> {
                            Text(stringResource(R.string.update_current), style = MaterialTheme.typography.bodyLarge)
                            if (s.lastUpdateCheck > 0) Muted(stringResource(R.string.update_checked, f.dateTime(s.lastUpdateCheck)))
                            Gap(12.dp)
                            OutlinedButton({ vm.checkUpdate() }) { Text(stringResource(R.string.update_check)) }
                        }
                        is UpdateState.Available -> {
                            Text(stringResource(R.string.update_available_title, u.release.version), style = MaterialTheme.typography.bodyLarge)
                            Muted(stringResource(R.string.update_size, f.num(u.release.size / 1_048_576.0, 1)))
                            Gap(12.dp)
                            Button({ vm.installUpdate(u.release) }) { Text(stringResource(R.string.update_install)) }
                        }
                        is UpdateState.Downloading -> {
                            Muted(stringResource(R.string.update_downloading, f.pct(u.progress * 100.0)))
                            Gap(12.dp)
                            LinearProgressIndicator({ u.progress }, Modifier.fillMaxWidth())
                        }
                        is UpdateState.NeedsPermission -> {
                            Muted(stringResource(R.string.update_permission))
                            Gap(12.dp)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button({ context.launchSafely(Updater.permissionIntent(context)) }) { Text(stringResource(R.string.grant_access)) }
                                OutlinedButton({ vm.installUpdate(u.release) }) { Text(stringResource(R.string.update_install)) }
                            }
                        }
                        is UpdateState.Installing -> { Muted(stringResource(R.string.update_installing)); Gap(12.dp); LinearProgressIndicator(Modifier.fillMaxWidth()) }
                        is UpdateState.Confirm -> {
                            Muted(stringResource(R.string.update_installing))
                            Gap(12.dp)
                            Button({ context.launchSafely(u.intent) }) { Text(stringResource(R.string.next)) }
                        }
                        is UpdateState.Failed -> {
                            Text(
                                stringResource(
                                    when (u.error) {
                                        UpdateError.OFFLINE -> R.string.update_err_offline
                                        UpdateError.NO_RELEASES -> R.string.update_err_none
                                        UpdateError.BAD_FILE -> R.string.update_err_file
                                        UpdateError.WRONG_SIGNATURE -> R.string.update_err_signature
                                        UpdateError.INSTALL -> R.string.update_err_install
                                    },
                                ),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Gap(12.dp)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button({ vm.checkUpdate() }) { Text(stringResource(R.string.try_again)) }
                                u.release?.let { r -> OutlinedButton({ context.openUrl(r.page) }) { Text(stringResource(R.string.update_open_page)) } }
                            }
                        }
                    }
                }
            }
            val notes = (state as? UpdateState.Available)?.release?.notes?.takeIf { it.isNotBlank() }
            if (notes != null) card("notes") { Panel(stringResource(R.string.changelog_title)) { Muted(notes) } }
            card("auto") {
                Panel { SwitchRow(stringResource(R.string.set_auto_update), s.checkUpdates, { v -> vm.edit { it.copy(checkUpdates = v) } }, stringResource(R.string.set_auto_update_note)) }
            }
        }
    }
}

@Composable
fun ChangelogScreen(back: () -> Unit) {
    Screen(stringResource(R.string.changelog_title), back) { pad ->
        CardGrid(pad) {
            card("v1") {
                Panel(stringResource(R.string.version, "1.0")) {
                    stringArrayResource(R.array.changelog_1_0).forEach { Muted("•  $it"); Gap(6.dp) }
                }
            }
        }
    }
}

@Composable
fun BackupScreen(vm: MainViewModel, s: Settings, back: () -> Unit) {
    val context = LocalContext.current
    val f = LocalFmt.current
    val done = stringResource(R.string.saved)
    val failed = stringResource(R.string.failed)
    fun toast(ok: Boolean) = Toast.makeText(context, if (ok) done else failed, Toast.LENGTH_LONG).show()
    fun later(change: (Settings) -> Settings) {
        vm.edit(change)
        BackupWorker.schedule(context, change(s))
    }
    val stamp = LocalDate.now().toString()
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { it?.let { u -> vm.writeBackup(u, ::toast) } }
    val csv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { it?.let { u -> vm.exportSessions(u, ::toast) } }
    val raw = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { it?.let { u -> vm.exportSamples(u, ::toast) } }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        it?.let { u ->
            vm.restore(u) { ok, n -> Toast.makeText(context, if (ok) context.resources.getQuantityString(R.plurals.restored, n, n) else failed, Toast.LENGTH_LONG).show() }
        }
    }
    val auto = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
        it?.let { u ->
            val kept = runCatching { context.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }.isSuccess
            if (kept) later { o -> o.copy(backupUri = u.toString()) } else toast(false)
        }
    }
    Screen(stringResource(R.string.backup_title), back) { pad ->
        CardGrid(pad) {
            card("auto") {
                Panel(stringResource(R.string.backup_auto), note = stringResource(R.string.backup_auto_note)) {
                    SwitchRow(stringResource(R.string.backup_auto_on), s.backupUri.isNotEmpty(), { v ->
                        if (v) auto.launch("battnavo-backup.json") else later { it.copy(backupUri = "") }
                    }, if (s.lastBackup > 0) stringResource(R.string.backup_last, f.dateTime(s.lastBackup)) else null)
                    if (s.backupUri.isNotEmpty()) {
                        ChoiceRow(
                            stringResource(R.string.backup_every), listOf(BackupEvery.DAILY to stringResource(R.string.daily), BackupEvery.WEEKLY to stringResource(R.string.weekly)), s.backupEvery,
                        ) { v -> later { it.copy(backupEvery = v) } }
                        SwitchRow(stringResource(R.string.backup_wifi), s.backupUnmetered, { v -> later { it.copy(backupUnmetered = v) } })
                    }
                    SwitchRow(stringResource(R.string.backup_samples), s.backupSamples, { v -> vm.edit { it.copy(backupSamples = v) } }, stringResource(R.string.backup_samples_note))
                }
            }
            card("manual") {
                Panel(stringResource(R.string.backup_manual)) {
                    LinkRow(stringResource(R.string.backup_save)) { save.launch("battnavo-$stamp.json") }
                    LinkRow(stringResource(R.string.backup_restore), stringResource(R.string.backup_restore_note)) { open.launch(arrayOf("application/json", "application/octet-stream", "text/*")) }
                }
            }
            card("csv") {
                Panel(stringResource(R.string.export_title), note = stringResource(R.string.export_note)) {
                    LinkRow(stringResource(R.string.export_sessions)) { csv.launch("battnavo-sessions-$stamp.csv") }
                    LinkRow(stringResource(R.string.export_samples)) { raw.launch("battnavo-readings-$stamp.csv") }
                }
            }
        }
    }
}

/** Reads the sensor for a few seconds and works out unit and direction. Runs by itself only the first time. */
@Composable
fun Calibrator(vm: MainViewModel, s: Settings, modifier: Modifier = Modifier) {
    val f = LocalFmt.current
    val context = LocalContext.current
    val readings = remember { mutableStateListOf<Pair<Long, Long>>() }
    var plugged by remember { mutableStateOf(true) }
    var run by rememberSaveable { mutableIntStateOf(if (s.calibratedSdk == 0) 1 else 0) }
    var result by remember { mutableStateOf<Calibration?>(null) }
    var finished by rememberSaveable { mutableStateOf(run == 0) }
    LaunchedEffect(run) {
        if (finished) return@LaunchedEffect
        readings.clear()
        val app = context.applicationContext as App
        var settled = 0L
        while (!finished) {
            val now = app.reader.read(s)
            plugged = now.charging
            // Many sensors keep reporting charging current for a while after the cable is pulled.
            if (plugged) settled = now.elapsedMs + SETTLE_MS
            if (plugged || now.elapsedMs < settled) readings.clear() else now.rawCurrent?.let { readings += now.elapsedMs to it }
            // No reading at all means the phone does not expose one.
            val missing = !plugged && now.rawCurrent == null
            if (readings.size >= STEPS || missing) {
                result = if (missing) null else Calibrator.analyse(readings.toList())
                vm.saveCalibration(result)
                finished = true
            }
            delay(400)
        }
    }
    Column(modifier.fillMaxWidth()) {
        if (!finished) {
            Text(stringResource(if (plugged) R.string.calibrate_unplug else R.string.calibrate_running), style = MaterialTheme.typography.bodyLarge)
            Gap(12.dp)
            LinearProgressIndicator({ readings.size / STEPS.toFloat() }, Modifier.fillMaxWidth())
            Gap(12.dp)
            Muted(stringResource(R.string.raw_reading) + ": " + (readings.lastOrNull()?.second?.toString() ?: "–"))
        } else {
            if (s.sensorMissing) Text(stringResource(R.string.calibrate_failed), style = MaterialTheme.typography.bodyLarge) else {
                Text(stringResource(R.string.calibrate_done), style = MaterialTheme.typography.bodyLarge, color = LocalTones.current.charge)
                Gap(12.dp)
                DataTable(
                    listOfNotNull(
                        TableRow(stringResource(R.string.calibrate_unit), listOf(unitName(s.currentUnit))),
                        TableRow(stringResource(R.string.calibrate_polarity), listOf(stringResource(signName(s.currentSign)))),
                        TableRow(stringResource(R.string.calibrate_rate), listOf(s.sensorUpdateMs?.let { stringResource(R.string.unit_s, f.num(it / 1000.0, 1)) } ?: "–")),
                        result?.let { TableRow(stringResource(R.string.calibrate_draw), listOf(f.ma(it.medianMa))) },
                    ),
                )
            }
            TextAction(stringResource(R.string.measure_again)) { finished = false; run++ }
        }
    }
}

private fun unitName(u: CurrentUnit?) = when (u) {
    CurrentUnit.MICROAMP -> "µA"
    CurrentUnit.TENTH_MILLIAMP -> "0.1 mA"
    CurrentUnit.MILLIAMP -> "mA"
    null -> "–"
}

private fun signName(s: CurrentSign) = when (s) {
    CurrentSign.STANDARD -> R.string.polarity_standard
    CurrentSign.REVERSED -> R.string.polarity_reversed
    CurrentSign.UNSIGNED -> R.string.polarity_unsigned
}

private const val SETTLE_MS = 12_000L
private const val STEPS = 20

@Composable
fun CalibrateScreen(vm: MainViewModel, s: Settings, back: () -> Unit) {
    var capacity by remember { mutableStateOf(false) }
    val f = LocalFmt.current
    if (capacity) CapacityDialog(vm, s) { capacity = false }
    Screen(stringResource(R.string.calibrate_title), back) { pad ->
        CardGrid(pad) {
            card("sensor") { Panel(stringResource(R.string.calibrate_sensor), note = stringResource(R.string.calibrate_text)) { Calibrator(vm, s) } }
            card("design") {
                Panel(stringResource(R.string.design), note = stringResource(R.string.design_help)) {
                    Text(if (s.designMah > 0) f.mah(s.designMah.toDouble()) else stringResource(R.string.not_set), style = Figures.medium)
                    TextAction(stringResource(R.string.set_design)) { capacity = true }
                }
            }
            card("manual") {
                Panel(stringResource(R.string.calibrate_manual), note = stringResource(R.string.calibrate_manual_note)) {
                    ChoiceRow(
                        stringResource(R.string.calibrate_unit), CurrentUnit.entries.map { it to unitName(it) }, s.currentUnit,
                    ) { v -> vm.editMeasurement { it.copy(currentUnit = v, sensorByUser = true, sensorMissing = false, calibratedSdk = Build.VERSION.SDK_INT, counterTrusted = null) } }
                    ChoiceRow(
                        stringResource(R.string.calibrate_polarity),
                        CurrentSign.entries.map { it to stringResource(signName(it)) }, s.currentSign,
                    ) { v -> vm.editMeasurement { it.copy(currentSign = v, sensorByUser = true) } }
                }
            }
            card("dual") {
                Panel(stringResource(R.string.dual_title)) {
                    SwitchRow(stringResource(R.string.dual_title), s.dualCell, { v -> vm.editMeasurement { it.copy(dualCell = v) } }, stringResource(R.string.dual_note))
                    SwitchRow(stringResource(R.string.series_title), s.seriesCells, { v -> vm.edit { it.copy(seriesCells = v) } }, stringResource(R.string.series_note), enabled = s.dualCell)
                }
            }
        }
    }
}

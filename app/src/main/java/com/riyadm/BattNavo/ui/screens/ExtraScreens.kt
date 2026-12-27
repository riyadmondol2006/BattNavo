package com.riyadm.BattNavo.ui.screens

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings as SystemSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.BattNavo.BuildConfig
import com.riyadm.BattNavo.R
import com.riyadm.BattNavo.core.PlugRules
import com.riyadm.BattNavo.core.SystemStats
import com.riyadm.BattNavo.core.UidUse
import com.riyadm.BattNavo.data.Settings
import com.riyadm.BattNavo.monitor.Gadget
import com.riyadm.BattNavo.monitor.Gadgets
import com.riyadm.BattNavo.monitor.SmartPlug
import com.riyadm.BattNavo.monitor.SystemStatsReader
import com.riyadm.BattNavo.ui.LocalFmt
import com.riyadm.BattNavo.ui.MainViewModel
import com.riyadm.BattNavo.ui.TEST_SECONDS
import com.riyadm.BattNavo.ui.components.CardGrid
import com.riyadm.BattNavo.ui.components.Chips
import com.riyadm.BattNavo.ui.components.DataTable
import com.riyadm.BattNavo.ui.components.Gap
import com.riyadm.BattNavo.ui.components.LinkRow
import com.riyadm.BattNavo.ui.components.Meter
import com.riyadm.BattNavo.ui.components.Muted
import com.riyadm.BattNavo.ui.components.Panel
import com.riyadm.BattNavo.ui.components.Screen
import com.riyadm.BattNavo.ui.components.Stat
import com.riyadm.BattNavo.ui.components.Stats
import com.riyadm.BattNavo.ui.components.SwitchRow
import com.riyadm.BattNavo.ui.components.TableRow
import com.riyadm.BattNavo.ui.components.TextAction
import com.riyadm.BattNavo.ui.components.card
import com.riyadm.BattNavo.ui.theme.Figures
import com.riyadm.BattNavo.ui.theme.LocalTones
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch

/** Lets a smart plug end the charge, which an app cannot do by itself. */
@Composable
fun PlugScreen(vm: MainViewModel, s: Settings, go: (String) -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    val f = LocalFmt.current
    var off by rememberSaveable { mutableStateOf(s.plugOffUrl) }
    var on by rememberSaveable { mutableStateOf(s.plugOnUrl) }
    val reachable = onResume { SmartPlug.canReachHome(context) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        // After a second refusal Android stops asking, so lead to the settings instead.
        if (!ok) context.launchSafely(Intent(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()))
    }
    fun allowed(): Boolean = reachable.also { if (!it) ask.launch(SmartPlug.LOCAL_NETWORK) }
    val good = SmartPlug.valid(off) && SmartPlug.valid(on)
    Screen(stringResource(R.string.plug_title), back) { pad ->
        CardGrid(pad) {
            card("main") {
                Panel {
                    Muted(stringResource(R.string.plug_text))
                    Gap(8.dp)
                    SwitchRow(stringResource(R.string.plug_on), s.plugOn, { v ->
                        if (v) allowed()
                        val here = SmartPlug.network(context)
                        vm.edit { it.copy(plugOn = v, plugOffUrl = off.trim(), plugOnUrl = on.trim(), plugNetwork = if (v) here else it.plugNetwork) }
                    }, stringResource(R.string.plug_on_note, f.pct(s.target)), enabled = s.plugOn || good && off.isNotBlank())
                    if (s.plugOn && !reachable) {
                        Muted(stringResource(R.string.plug_permission))
                        TextAction(stringResource(R.string.allow)) { ask.launch(SmartPlug.LOCAL_NETWORK) }
                    }
                    Gap(6.dp)
                    Muted(stringResource(R.string.plug_network))
                }
            }
            card("off") { Address(R.string.plug_off_url, stringResource(R.string.plug_off_note, f.pct(s.target)), off, s.plugPost, ::allowed) { off = it } }
            card("onurl") {
                Address(R.string.plug_on_url, stringResource(R.string.plug_on_url_note, f.pct(PlugRules.lowLimit(s.target, s.plugLow))), on, s.plugPost, ::allowed) { on = it }
            }
            card("options") {
                Panel(stringResource(R.string.settings)) {
                    SliderRow(stringResource(R.string.plug_low), PlugRules.lowLimit(s.target, s.plugLow), 10..(minOf(70, s.target - 10) / 5 * 5), { f.pct(it) }, 5) { v -> vm.edit { it.copy(plugLow = v) } }
                    SwitchRow(stringResource(R.string.plug_post), s.plugPost, { v -> vm.edit { it.copy(plugPost = v) } }, stringResource(R.string.plug_post_note))
                    LinkRow(stringResource(R.string.set_target), value = f.pct(s.target)) { go("charge") }
                    Button({ vm.edit { it.copy(plugOffUrl = off.trim(), plugOnUrl = on.trim(), plugOn = it.plugOn && off.isNotBlank()) } }, enabled = good && (off.trim() != s.plugOffUrl || on.trim() != s.plugOnUrl)) { Text(stringResource(R.string.save)) }
                }
            }
            card("examples") {
                Panel(stringResource(R.string.plug_examples)) {
                    Muted("Shelly")
                    Code("http://192.168.1.20/relay/0?turn=off")
                    Muted("Tasmota")
                    Code("http://192.168.1.20/cm?cmnd=Power%20Off")
                    Muted("Home Assistant (POST)")
                    Code("http://192.168.1.5:8123/api/webhook/phone-full")
                }
            }
        }
    }
}

@Composable
private fun Code(text: String) {
    SelectionContainer { Text(text, Modifier.padding(bottom = 10.dp), style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)) }
}

@Composable
private fun Address(label: Int, note: String, value: String, post: Boolean, allowed: () -> Boolean, change: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var result by remember(value) { mutableStateOf<Boolean?>(null) }
    var busy by remember { mutableStateOf(false) }
    val ok = SmartPlug.valid(value)
    Panel(stringResource(label), note = note) {
        OutlinedTextField(
            value, { change(it.take(500)) }, Modifier.fillMaxWidth(), singleLine = true, isError = !ok, placeholder = { Text("http://") },
            label = { Text(stringResource(R.string.plug_address)) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextAction(stringResource(R.string.plug_test), enabled = ok && value.isNotBlank() && !busy) {
                if (!allowed()) return@TextAction
                busy = true
                scope.launch { result = SmartPlug.call(value, post); busy = false }
            }
            result?.let { Text(stringResource(if (it) R.string.plug_test_ok else R.string.plug_test_failed), color = if (it) LocalTones.current.charge else LocalTones.current.heat) }
        }
    }
}

@Composable
fun GadgetCard(list: List<Gadget>) {
    val f = LocalFmt.current
    val t = LocalTones.current
    Panel(stringResource(R.string.gadgets_title)) {
        list.forEach { g ->
            Row(Modifier.fillMaxWidth()) {
                Text(g.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                Text(if (g.level == null) stringResource(R.string.not_reported) else f.pct(g.level), style = Figures.row)
            }
            Gap(6.dp)
            if (g.level != null) Meter(g.level / 100f, if (g.level <= 20) t.heat else t.charge)
            Gap(12.dp)
        }
    }
}

@Composable
fun GadgetsScreen(vm: MainViewModel, back: () -> Unit) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(Gadgets.allowed(context)) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
    val list by remember(allowed) { if (allowed) vm.gadgets else emptyFlow() }.collectAsStateWithLifecycle(emptyList())
    Screen(stringResource(R.string.gadgets_title), back) { pad ->
        CardGrid(pad) {
            when {
                !allowed -> card("ask") {
                    Panel {
                        Muted(stringResource(R.string.gadgets_permission))
                        Gap(12.dp)
                        Button({ if (Build.VERSION.SDK_INT >= 31) ask.launch(Manifest.permission.BLUETOOTH_CONNECT) }) { Text(stringResource(R.string.allow)) }
                    }
                }
                list.isEmpty() -> card("none") { Panel { Muted(stringResource(R.string.gadgets_none)) } }
                else -> card("list") { GadgetCard(list) }
            }
            card("info") { Panel { Muted(stringResource(R.string.gadgets_info)) } }
        }
    }
}

private enum class Culprit { POWER, AWAKE, WAKELOCKS, KERNEL }

/** Android's own statistics, including what runs in the background. */
@Composable
fun BackgroundScreen(back: () -> Unit) {
    val context = LocalContext.current
    val f = LocalFmt.current
    val granted = onResume { SystemStatsReader.granted(context) }
    var stats by remember { mutableStateOf<SystemStats?>(null) }
    var loading by remember { mutableStateOf(true) }
    var show by rememberSaveable { mutableStateOf(Culprit.POWER) }
    var all by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(granted) {
        loading = true
        stats = if (granted) SystemStatsReader.read(context) else null
        loading = false
    }
    Screen(stringResource(R.string.background_title), back) { pad ->
        CardGrid(pad) {
            val x = stats
            if (!granted) card("grant") {
                Panel(stringResource(R.string.grant_title)) {
                    Muted(stringResource(R.string.background_grant))
                    Gap(10.dp)
                    Code("adb shell pm grant ${BuildConfig.APPLICATION_ID} android.permission.DUMP")
                    Code("adb shell pm grant ${BuildConfig.APPLICATION_ID} android.permission.PACKAGE_USAGE_STATS")
                }
            } else if (loading) card("wait") { Panel { Muted(stringResource(R.string.measuring)); Gap(10.dp); LinearProgressIndicator(Modifier.fillMaxWidth()) } }
            else if (x == null) card("failed") { Panel { Muted(stringResource(R.string.background_failed)) } }
            // Right after a reset the report mixes in time on the charger, which yields absurd numbers.
            else if (x.batteryMs < 10 * 60_000) card("early") { Panel { Muted(stringResource(R.string.usage_empty_text)) } }
            else {
                card("list") {
                    Panel(stringResource(R.string.background_since), note = stringResource(R.string.background_span, f.duration(x.batteryMs))) {
                        Chips(
                            listOf(
                                Culprit.POWER to stringResource(R.string.battery_used), Culprit.AWAKE to stringResource(R.string.kept_awake),
                                Culprit.WAKELOCKS to stringResource(R.string.wakelocks), Culprit.KERNEL to stringResource(R.string.kernel_wakelocks),
                            ),
                            show,
                        ) { show = it; all = false }
                        val limit = if (all) 200 else 12
                        val rows: List<Triple<String, String, String>> = when (show) {
                            Culprit.POWER -> x.apps.filter { it.mah >= 0.01 }.take(limit).map { Triple(owner(it), f.mahFine(it.mah), if (it.awakeMs >= 1_000) stringResource(R.string.kept_awake) + ": " + span(it.awakeMs) else "") }
                            Culprit.AWAKE -> x.apps.filter { it.awakeMs >= 1_000 || it.alarms > 0 }.sortedByDescending { it.awakeMs }.take(limit).map { Triple(owner(it), span(it.awakeMs), if (it.alarms > 0) stringResource(R.string.wakeups, it.alarms) else "") }
                            Culprit.WAKELOCKS -> x.wakelocks.filter { it.ms >= 1_000 }.take(limit).map { Triple(shortName(it.name), span(it.ms), if (it.uid < 10_000) systemName(it.uid) else it.packages.firstOrNull() ?: systemName(it.uid)) }
                            Culprit.KERNEL -> x.kernel.filter { it.ms >= 1_000 }.take(limit).map { Triple(it.name, span(it.ms), "") }
                        }
                        if (rows.isEmpty()) return@Panel Muted(stringResource(R.string.background_empty), Modifier.padding(top = 8.dp))
                        rows.forEach { (name, value, extra) ->
                            Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                                    Text(name, style = MaterialTheme.typography.bodyLarge)
                                    if (extra.isNotEmpty()) Text(extra, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Text(value, style = Figures.row)
                            }
                        }
                        if (rows.size == 12) TextAction(stringResource(R.string.show_more)) { all = true }
                    }
                }
                card("info") { Panel { Muted(stringResource(R.string.background_info)) } }
            }
        }
    }
}

@Composable
private fun span(ms: Long): String = if (ms < 60_000) stringResource(R.string.unit_s, LocalFmt.current.num(ms / 1000.0)) else LocalFmt.current.duration(ms)

// Job wakelocks are named after the package and the full class; the last word says it all.
private fun shortName(name: String) = if (name.contains('/')) name.substringAfterLast('/').substringAfterLast('.').ifEmpty { name } else name

private fun systemName(uid: Int) = when (uid) {
    0 -> "Linux kernel"
    1000 -> "Android system"
    1001 -> "Phone"
    1002 -> "Bluetooth"
    1010 -> "Wi-Fi"
    1013, 1041, 1046 -> "Media"
    1021 -> "GPS"
    1027 -> "NFC"
    1036 -> "System log"
    1051 -> "DNS"
    1066 -> "System statistics"
    1072 -> "Graphics"
    1082 -> "App optimizer"
    1073 -> "Network stack"
    2000 -> "adb shell"
    else -> "UID $uid"
}

@Composable
private fun owner(u: UidUse): String {
    val pkg = u.packages.firstOrNull()
    return if (u.uid < 10_000 || pkg == null) systemName(u.uid) else appLabel(pkg).name
}

/** A one-minute test for a charger or cable, without charging for hours to compare. */
@Composable
fun QuickTestCard(vm: MainViewModel) {
    val f = LocalFmt.current
    val t = LocalTones.current
    val run by vm.test.collectAsStateWithLifecycle()
    val live by vm.live.collectAsStateWithLifecycle()
    val tests by remember { vm.app.dao.tests() }.collectAsStateWithLifecycle(emptyList())
    var name by rememberSaveable { mutableStateOf("") }
    Panel(stringResource(R.string.test_title), note = stringResource(R.string.test_note)) {
        val r = run
        if (r != null && r.done == null) {
            Text(f.watts(r.watts.lastOrNull()), style = Figures.large, color = t.charge)
            Gap(8.dp)
            LinearProgressIndicator({ r.seconds / TEST_SECONDS.toFloat() }, Modifier.fillMaxWidth())
            Gap(8.dp)
            Muted(stringResource(R.string.test_running, TEST_SECONDS - r.seconds))
        } else {
            r?.done?.let { d ->
                Stats {
                    Stat(stringResource(R.string.average_power), f.watts(d.avgW), color = t.charge)
                    Stat(stringResource(R.string.peak_power), f.watts(d.peakW))
                    Stat(stringResource(R.string.current), f.ma(d.avgMa))
                }
                Gap(12.dp)
            }
            val ready = live?.now?.charging == true && live?.now?.currentMa != null
            OutlinedTextField(name, { name = it.take(40) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.charger_name)) })
            Gap(10.dp)
            Button({ vm.runTest(name) }, enabled = ready && name.isNotBlank()) { Text(stringResource(R.string.start)) }
            if (!ready) Muted(stringResource(R.string.test_plug_in), Modifier.padding(top = 6.dp))
        }
        if (tests.isNotEmpty()) {
            Gap(16.dp)
            val top = tests.maxOf { it.avgW }.coerceAtLeast(0.1)
            tests.sortedByDescending { it.avgW }.take(20).forEach { x ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Row {
                            Text(x.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            Text(f.watts(x.avgW), style = Figures.row)
                        }
                        Gap(4.dp)
                        Meter((x.avgW / top).toFloat(), t.charge)
                        Text(f.dateTime(x.time) + "  ·  " + stringResource(R.string.test_at, f.pct(x.level)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton({ vm.deleteTest(x.id) }) { Icon(Icons.Rounded.Delete, stringResource(R.string.delete)) }
                }
            }
        }
    }
}

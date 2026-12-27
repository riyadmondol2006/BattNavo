package com.riyadm.BattNavo.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings as SystemSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.Cable
import androidx.compose.material.icons.rounded.DashboardCustomize
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.HourglassBottom
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.Power
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.SensorsOff
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.BattNavo.R
import com.riyadm.BattNavo.core.Predictor
import com.riyadm.BattNavo.data.Metric
import com.riyadm.BattNavo.data.Settings
import com.riyadm.BattNavo.monitor.Live
import com.riyadm.BattNavo.monitor.Monitor
import com.riyadm.BattNavo.monitor.TracePoint
import com.riyadm.BattNavo.tile.BatteryTile
import com.riyadm.BattNavo.ui.LocalFmt
import com.riyadm.BattNavo.ui.MainViewModel
import com.riyadm.BattNavo.ui.components.CardGrid
import com.riyadm.BattNavo.ui.components.Chips
import com.riyadm.BattNavo.ui.components.Dial
import com.riyadm.BattNavo.ui.components.Gap
import com.riyadm.BattNavo.ui.components.Line
import com.riyadm.BattNavo.ui.components.LineChart
import com.riyadm.BattNavo.ui.components.LinkRow
import com.riyadm.BattNavo.ui.components.Muted
import com.riyadm.BattNavo.ui.components.Notice
import com.riyadm.BattNavo.ui.components.Panel
import com.riyadm.BattNavo.ui.components.Screen
import com.riyadm.BattNavo.ui.components.Stat
import com.riyadm.BattNavo.ui.components.Stats
import com.riyadm.BattNavo.ui.components.card
import com.riyadm.BattNavo.ui.theme.Figures
import com.riyadm.BattNavo.ui.theme.LocalTones
import com.riyadm.BattNavo.update.UpdateState
import com.riyadm.BattNavo.widget.BatteryWidgetReceiver
import com.riyadm.BattNavo.widget.GraphWidgetReceiver
import com.riyadm.BattNavo.widget.LevelWidgetReceiver
import com.riyadm.BattNavo.widget.canPinWidget
import com.riyadm.BattNavo.widget.pinWidget
import kotlin.math.abs

fun Context.openUrl(url: String) = launchSafely(Intent(Intent.ACTION_VIEW, url.toUri()))

fun Context.launchSafely(intent: Intent): Boolean = runCatching { startActivity(intent) }.isSuccess

/** Recomputed whenever the user returns, because permissions change outside the app. */
@Composable
fun <T> onResume(read: () -> T): T {
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
    return remember(tick) { read() }
}

@Composable
fun HomeScreen(vm: MainViewModel, s: Settings, go: (String) -> Unit) {
    val live by vm.live.collectAsStateWithLifecycle()
    val trace by vm.trace.collectAsStateWithLifecycle()
    val night by vm.night.collectAsStateWithLifecycle(null)
    val gadgets by vm.gadgets.collectAsStateWithLifecycle(emptyList())
    val f = LocalFmt.current
    Screen(
        stringResource(R.string.app_name),
        actions = {
            IconButton({ go("settings") }) { Icon(Icons.Rounded.Settings, stringResource(R.string.settings)) }
            Menu(vm, go)
        },
    ) { pad ->
        CardGrid(pad) {
            notices(vm, s, go)
            val l = live
            if (l == null || !s.monitorOn) {
                card("off") {
                    if (!s.monitorOn) Panel(stringResource(R.string.monitor_off_title)) {
                        Muted(stringResource(R.string.monitor_off_text))
                        Gap(14.dp)
                        Button(vm::startMonitoring) { Text(stringResource(R.string.monitor_start)) }
                    } else Panel { Muted(stringResource(R.string.status_starting)) }
                }
            } else {
                card("dial") { DialCard(l, s) { go(if (l.now.charging) "charge" else "usage") } }
                card("time") { TimeCard(l, s) }
                card("graph") { GraphCard(trace, l) }
                if (gadgets.isNotEmpty()) card("gadgets") { GadgetCard(gadgets) }
                night?.let { n ->
                    card("night") {
                        Panel(stringResource(R.string.night_title), note = stringResource(R.string.range, f.time(n.start), f.time(n.end))) {
                            Stats {
                                Stat(stringResource(R.string.night_used), f.pct(n.drop))
                                Stat(stringResource(R.string.night_rate), f.pctH(n.pctPerHour), color = if (n.pctPerHour > 2) LocalTones.current.drain else MaterialTheme.colorScheme.onSurface)
                                Stat(stringResource(R.string.deep_sleep), f.pct(n.sleepShare * 100))
                            }
                            Gap(10.dp)
                            Muted(
                                stringResource(
                                    when {
                                        n.pctPerHour <= 1.0 -> R.string.night_good
                                        n.pctPerHour <= 2.0 -> R.string.night_ok
                                        n.sleepShare < 0.6 -> R.string.night_awake
                                        else -> R.string.night_high
                                    },
                                ),
                            )
                        }
                    }
                }
                card("tools") {
                    Panel(stringResource(R.string.tools_title)) {
                        LinkRow(stringResource(R.string.chargers_title), stringResource(R.string.chargers_note), icon = Icons.Rounded.Cable) { go("chargers") }
                        LinkRow(stringResource(R.string.plug_title), stringResource(R.string.plug_note), icon = Icons.Rounded.Power) { go("plug") }
                        LinkRow(stringResource(R.string.background_title), stringResource(R.string.background_note), icon = Icons.Rounded.Radar) { go("background") }
                        LinkRow(stringResource(R.string.gadgets_title), stringResource(R.string.gadgets_note), icon = Icons.Rounded.Headphones) { go("gadgets") }
                        LinkRow(stringResource(R.string.overlay_title), stringResource(R.string.overlay_note), icon = Icons.Rounded.PictureInPictureAlt) { go("overlay") }
                        LinkRow(stringResource(R.string.facts_title), stringResource(R.string.facts_note), icon = Icons.Rounded.BatteryFull) { go("battery") }
                        val context = LocalContext.current
                        var choosing by rememberSaveable { mutableStateOf(false) }
                        if (canPinWidget(context)) LinkRow(stringResource(R.string.add_widget), stringResource(R.string.widget_text), icon = Icons.Rounded.Widgets) { choosing = true }
                        if (choosing) AlertDialog(
                            { choosing = false }, title = { Text(stringResource(R.string.add_widget)) },
                            text = {
                                Column {
                                    LinkRow(stringResource(R.string.widget_name), stringResource(R.string.widget_text)) { choosing = false; pinWidget(context, BatteryWidgetReceiver::class.java) }
                                    LinkRow(stringResource(R.string.widget_level), stringResource(R.string.widget_level_text)) { choosing = false; pinWidget(context, LevelWidgetReceiver::class.java) }
                                    LinkRow(stringResource(R.string.widget_graph), stringResource(R.string.widget_graph_text)) { choosing = false; pinWidget(context, GraphWidgetReceiver::class.java) }
                                }
                            },
                            confirmButton = { TextButton({ choosing = false }) { Text(stringResource(R.string.cancel)) } },
                        )
                        if (Build.VERSION.SDK_INT >= 33) LinkRow(stringResource(R.string.add_tile), stringResource(R.string.add_tile_note), icon = Icons.Rounded.DashboardCustomize) { BatteryTile.offer(context, alarm = false) }
                        if (Build.VERSION.SDK_INT >= 33) LinkRow(stringResource(R.string.add_alarm_tile), stringResource(R.string.add_alarm_tile_note), icon = Icons.Rounded.NotificationsActive) { BatteryTile.offer(context, alarm = true) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Menu(vm: MainViewModel, go: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val context = LocalContext.current
    Box {
        IconButton({ open = true }) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.more)) }
        DropdownMenu(open, { open = false }) {
            fun item(action: () -> Unit) = { open = false; action() }
            DropdownMenuItem({ Text(stringResource(R.string.menu_guide)) }, item { go("guide") })
            DropdownMenuItem({ Text(stringResource(R.string.calibrate_title)) }, item { go("calibrate") })
            DropdownMenuItem({ Text(stringResource(R.string.changelog_title)) }, item { go("changelog") })
            DropdownMenuItem({ Text(stringResource(R.string.update_title)) }, item { go("update") })
            DropdownMenuItem({ Text(stringResource(R.string.menu_exit)) }, item { vm.exit { (context as? Activity)?.finishAndRemoveTask() } })
        }
    }
}

private fun androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope.notices(vm: MainViewModel, s: Settings, go: (String) -> Unit) = card("notices", wide = true) {
    val context = LocalContext.current
    val f = LocalFmt.current
    val update by vm.update.collectAsStateWithLifecycle()
    val gap by vm.lastGap.collectAsStateWithLifecycle(null)
    val dual by vm.dualCellHint.collectAsStateWithLifecycle(false)
    val canNotify = onResume { vm.app.notifications.allowed() }
    val unrestricted = onResume { Monitor.isUnrestricted(context) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) context.launchSafely(Intent(SystemSettings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(SystemSettings.EXTRA_APP_PACKAGE, context.packageName))
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        (update as? UpdateState.Available)?.release?.takeIf { it.version != s.skippedVersion }?.let { r ->
            Notice(
                Icons.Rounded.SystemUpdate, stringResource(R.string.update_available_title, r.version), stringResource(R.string.update_available_text),
                stringResource(R.string.view), { go("update") }, { vm.edit { it.copy(skippedVersion = r.version) } },
            )
        }
        if (!canNotify && "notify" !in s.hiddenTips) Notice(
            Icons.Rounded.NotificationsOff, stringResource(R.string.notice_notify_title), stringResource(R.string.notice_notify_text), stringResource(R.string.allow),
            {
                if (Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
                else context.launchSafely(Intent(SystemSettings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(SystemSettings.EXTRA_APP_PACKAGE, context.packageName))
            },
            { vm.edit { it.copy(hiddenTips = it.hiddenTips + "notify") } },
        )
        if (!unrestricted && "power" !in s.hiddenTips) Notice(
            Icons.Rounded.BatteryAlert, stringResource(R.string.notice_power_title), stringResource(R.string.notice_power_text), stringResource(R.string.allow),
            { context.requestUnrestricted() }, { vm.edit { it.copy(hiddenTips = it.hiddenTips + "power") } },
        )
        if (s.sensorMissing && "sensor" !in s.hiddenTips) Notice(
            Icons.Rounded.SensorsOff, stringResource(R.string.notice_sensor_title), stringResource(R.string.notice_sensor_text), stringResource(R.string.try_again),
            { go("calibrate") }, { vm.edit { it.copy(hiddenTips = it.hiddenTips + "sensor") } },
        )
        if (dual && "dual" !in s.hiddenTips) Notice(
            Icons.Rounded.ViewAgenda, stringResource(R.string.notice_dual_title), stringResource(R.string.notice_dual_text), stringResource(R.string.turn_on),
            { vm.editMeasurement { it.copy(dualCell = true) } }, { vm.edit { it.copy(hiddenTips = it.hiddenTips + "dual") } },
        )
        gap?.takeIf { s.detectGaps && it.reason == "killed" && it.end > s.gapSeen }?.let { g ->
            Notice(
                Icons.Rounded.HourglassBottom, stringResource(R.string.notice_gap_title),
                stringResource(R.string.notice_gap_text, f.dateTime(g.start), f.duration(g.end - g.start)), stringResource(R.string.show_fix),
                { context.openUrl("https://dontkillmyapp.com/" + Build.MANUFACTURER.lowercase().filter { it.isLetterOrDigit() }) },
                { vm.edit { it.copy(gapSeen = g.end) } },
            )
        }
    }
}

@android.annotation.SuppressLint("BatteryLife")
fun Context.requestUnrestricted() {
    if (!launchSafely(Intent(SystemSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:$packageName".toUri()))) {
        launchSafely(Intent(SystemSettings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    }
}

@Composable
private fun DialCard(l: Live, s: Settings, onClick: () -> Unit) {
    val f = LocalFmt.current
    val t = LocalTones.current
    val now = l.now
    val color = when {
        l.held -> MaterialTheme.colorScheme.primary
        now.charging -> t.charge
        now.level <= 15 -> t.heat
        else -> MaterialTheme.colorScheme.primary
    }
    val state = stringResource(if (l.full) R.string.state_full else if (l.held) R.string.state_held else if (now.charging) R.string.state_charging else R.string.state_discharging)
    val left = when {
        l.full -> stringResource(R.string.dial_full)
        l.held -> stringResource(R.string.held_note)
        now.charging && now.level >= 100 -> stringResource(R.string.dial_topping)
        now.charging -> {
            val goal = if (s.alarmOn && now.level < s.target) s.target else 100
            Predictor.charge(l.session, now.level, goal, l.smoothMa, true, l.capacityMah).mixedMs?.let { stringResource(R.string.time_to, f.duration(it), f.pct(goal)) }
                ?: stringResource(R.string.measuring)
        }
        else -> stringResource(R.string.time_left, f.duration(l.profile.remainingMs(now.level, l.profile.mixedPctH)))
    }
    Panel(onClick = onClick) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Dial(now.level, s.target.takeIf { s.alarmOn }, color, t.drain, now.charging && !l.full && !l.held, "$state, ${f.pct(now.level)}, $left") {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 46.dp)) {
                    Text(state, style = MaterialTheme.typography.labelLarge, color = color)
                    Text(f.pct(now.level), style = Figures.hero, maxLines = 1, softWrap = false)
                    Text(left, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                }
            }
            Gap(16.dp)
            Stats {
                Stat(stringResource(R.string.current), f.ma(now.currentMa), style = Figures.small)
                Stat(stringResource(R.string.power), f.watts(now.powerW?.let { abs(it) }), style = Figures.small)
                Stat(stringResource(R.string.temperature), f.temp(now.tempC), style = Figures.small, color = if (now.tempC >= s.hotC) t.heat else MaterialTheme.colorScheme.onSurface)
                Stat(stringResource(R.string.voltage), f.volts(now.voltageMv), style = Figures.small)
            }
        }
    }
}

@Composable
private fun TimeCard(l: Live, s: Settings) {
    val f = LocalFmt.current
    val now = l.now
    if (now.charging) {
        if (l.full) return Panel(stringResource(R.string.time_charge_title)) { Muted(stringResource(R.string.alert_full_text)) }
        if (l.held) return Panel(stringResource(R.string.time_charge_title)) { Muted(stringResource(R.string.held_note)) }
        Panel(stringResource(R.string.time_charge_title)) { ChargeTimes(l, s) }
    } else Panel(stringResource(R.string.time_left_title), note = if (l.profile.rough) stringResource(R.string.rough_note) else stringResource(R.string.based_week)) {
        Stats {
            Stat(stringResource(R.string.use_mixed), f.duration(l.profile.remainingMs(now.level, l.profile.mixedPctH)))
            Stat(stringResource(R.string.screen_on), f.duration(l.profile.remainingMs(now.level, l.profile.onPctH)))
            Stat(stringResource(R.string.screen_off), f.duration(l.profile.remainingMs(now.level, l.profile.offPctH)))
        }
        if (now.level > s.low) {
            Gap(10.dp)
            Muted(stringResource(R.string.until, f.pct(s.low)) + ": " + f.duration(l.profile.remainingMs(now.level - s.low, l.profile.mixedPctH)))
        }
    }
}

@Composable
fun ChargeTimes(l: Live, s: Settings) {
    val f = LocalFmt.current
    val now = l.now
    @Composable fun goal(target: Int) {
        val e = Predictor.charge(l.session, now.level, target, l.smoothMa, now.screenOn, l.capacityMah)
        Muted(stringResource(R.string.until, f.pct(target)))
        Gap(6.dp)
        Stats {
            Stat(stringResource(R.string.at_this_rate), f.duration(e.mixedMs), style = Figures.small)
            Stat(stringResource(R.string.screen_on), f.duration(e.onMs), style = Figures.small)
            Stat(stringResource(R.string.screen_off), f.duration(e.offMs), style = Figures.small)
        }
    }
    if (s.alarmOn && now.level < s.target) {
        goal(s.target)
        Gap(16.dp)
    }
    goal(100)
    l.systemChargeMs?.let {
        Gap(12.dp)
        Muted(stringResource(R.string.system_estimate, f.duration(it)))
    }
}

@Composable
private fun GraphCard(trace: List<TracePoint>, l: Live) {
    val f = LocalFmt.current
    val t = LocalTones.current
    var metric by rememberSaveable { mutableStateOf(Metric.CURRENT) }
    Panel(stringResource(R.string.live_title), note = stringResource(R.string.live_note)) {
        Chips(
            listOf(
                Metric.CURRENT to stringResource(R.string.current), Metric.POWER to stringResource(R.string.power),
                Metric.TEMPERATURE to stringResource(R.string.temperature), Metric.VOLTAGE to stringResource(R.string.voltage),
            ),
            metric,
        ) { metric = it }
        val values = trace.map { p ->
            p.time.toDouble() to when (metric) {
                Metric.CURRENT -> p.ma
                Metric.POWER -> p.watts
                Metric.TEMPERATURE -> f.tempValue(p.tempC.toDouble())
                else -> p.mv / 1000.0
            }
        }
        if (values.count { it.second != null } < 2) {
            Gap(8.dp)
            Muted(stringResource(if (l.now.currentMa == null && metric in setOf(Metric.CURRENT, Metric.POWER)) R.string.waiting_unplugged else R.string.measuring))
        } else {
            Gap(8.dp)
            val end = trace.last().time
            val color: Color = when (metric) {
                Metric.TEMPERATURE -> t.heat
                Metric.VOLTAGE -> t.sleep
                else -> if (l.now.charging) t.charge else t.drain
            }
            val span = (end - trace.first().time).coerceAtLeast(30_000)
            LineChart(
                listOf(Line(values, color, fill = metric == Metric.CURRENT || metric == Metric.POWER)),
                (end - span).toDouble(), end.toDouble(),
                yLabel = { f.num(it, if (metric == Metric.CURRENT) 0 else if (metric == Metric.VOLTAGE) 2 else 1) },
                xLabel = { x -> f.duration(((end - x)).toLong()).let { if (end - x < 30_000) "" else "−$it" } },
                description = stringResource(R.string.live_title),
                includeZero = metric == Metric.CURRENT || metric == Metric.POWER,
            )
        }
    }
}

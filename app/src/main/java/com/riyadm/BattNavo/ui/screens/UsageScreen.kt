package com.riyadm.BattNavo.ui.screens

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings as SystemSettings
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.BattNavo.R
import com.riyadm.BattNavo.core.Comparison
import com.riyadm.BattNavo.core.Insights
import com.riyadm.BattNavo.core.Session
import com.riyadm.BattNavo.core.UsageProfile
import com.riyadm.BattNavo.data.AppTotal
import com.riyadm.BattNavo.data.Settings
import com.riyadm.BattNavo.monitor.AppUsageTracker
import com.riyadm.BattNavo.monitor.Live
import com.riyadm.BattNavo.ui.LocalFmt
import com.riyadm.BattNavo.ui.MainViewModel
import com.riyadm.BattNavo.ui.components.CardGrid
import com.riyadm.BattNavo.ui.components.Chips
import com.riyadm.BattNavo.ui.components.DataTable
import com.riyadm.BattNavo.ui.components.Gap
import com.riyadm.BattNavo.ui.components.Legend
import com.riyadm.BattNavo.ui.components.Meter
import com.riyadm.BattNavo.ui.components.Muted
import com.riyadm.BattNavo.ui.components.Panel
import com.riyadm.BattNavo.ui.components.Screen
import com.riyadm.BattNavo.ui.components.SplitBar
import com.riyadm.BattNavo.ui.components.Stat
import com.riyadm.BattNavo.ui.components.Stats
import com.riyadm.BattNavo.ui.components.TableRow
import com.riyadm.BattNavo.ui.components.TextAction
import com.riyadm.BattNavo.ui.components.card
import com.riyadm.BattNavo.ui.theme.Figures
import com.riyadm.BattNavo.ui.theme.LocalTones
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun UsageScreen(vm: MainViewModel, s: Settings, go: (String) -> Unit) {
    val live by vm.live.collectAsStateWithLifecycle()
    val sessions by vm.sessions.collectAsStateWithLifecycle()
    val l = live
    val now = l != null && !l.now.charging
    val shown = if (now) l!!.session else sessions?.firstOrNull { !it.charging && it.activeMs > 60_000 }
    Screen(stringResource(R.string.tab_usage)) { pad ->
        CardGrid(pad) {
            if (shown == null) card("empty") { Panel(stringResource(R.string.usage_empty_title)) { Muted(stringResource(R.string.usage_empty_text)) } }
            else {
                if (now) card("status") { StatusCard(l!!) }
                card("totals") { UsageTotals(shown, last = !now) }
                card("speed") { UsageSpeed(shown) }
                card("sleep") { SleepCard(shown) }
                card("apps") { AppsCard(vm, s, shown) }
            }
            sessions?.let { all ->
                card("sincefull") { SinceFullCard(all, s) }
                val change = Insights.compare(all, s.osUpdates, System.currentTimeMillis())
                if (change != null) card("update") { UpdateEffectCard(change) }
            }
            card("background") { Panel(stringResource(R.string.background_title), onClick = { go("background") }) { Muted(stringResource(R.string.background_note)) } }
            l?.let {
                card("average") { AverageCard(it.profile) }
                card("fullday") { FullBatteryCard(it.profile) }
            }
            tip(vm, s, "sleep", R.string.tip_sleep_title, R.string.tip_sleep)
            tip(vm, s, "units", R.string.tip_units_title, R.string.tip_units)
            tip(vm, s, "estimates", R.string.tip_estimates_title, R.string.tip_estimates)
        }
    }
}

@Composable
private fun StatusCard(l: Live) {
    val f = LocalFmt.current
    val t = LocalTones.current
    val now = l.now
    val used = now.currentMa?.let { abs(it) }
    Panel(stringResource(R.string.status_title), note = stringResource(R.string.since, f.dateTime(l.session.startTime))) {
        Gauge(stringResource(R.string.current), f.ma(now.currentMa), ((used ?: 0.0) / 2500).toFloat(), t.drain)
        Gauge(stringResource(R.string.power), f.watts(now.powerW?.let { abs(it) }), ((now.powerW?.let { abs(it) } ?: 0.0) / 10).toFloat(), t.drain)
        val pctH = used?.let { if (l.capacityMah > 0) it / l.capacityMah * 100 else null }
        Gauge(stringResource(R.string.speed_now), f.pctH(pctH), ((pctH ?: 0.0) / 50).toFloat(), t.drain)
        Gauge(stringResource(R.string.voltage), f.volts(now.voltageMv), (now.voltageMv - 3000) / 1500f, t.sleep)
        Gauge(stringResource(R.string.temperature), f.temp(now.tempC), (now.tempC - 15) / 35f, if (now.tempC >= 40) t.heat else t.charge)
    }
}

@Composable
fun UsageTotals(s: Session, last: Boolean = false) {
    val f = LocalFmt.current
    val t = LocalTones.current
    fun m(v: Double) = v.takeIf { s.measured }
    Panel(
        stringResource(if (last) R.string.used_last else R.string.used_title),
        note = stringResource(R.string.range_levels, f.pct(s.startLevel), f.pct(s.endLevel), f.duration(s.spanMs)),
    ) {
        SplitBar(listOf(s.onPct to t.drain, s.awakePct to t.heat, s.sleepPct to t.sleep), stringResource(R.string.used_title))
        Gap(12.dp)
        DataTable(
            buildList {
                add(TableRow(stringResource(R.string.total), listOf(f.pct(s.levelDelta), f.mah(m(s.totalMah)), f.duration(s.spanMs)), strong = true))
                add(TableRow(stringResource(R.string.screen_on), listOf(f.pct(s.onPct), f.mah(m(s.onMah)), f.duration(s.onMs)), t.drain))
                add(TableRow(stringResource(R.string.screen_off), listOf(f.pct(s.offPct), f.mah(m(s.offMah)), f.duration(s.offMs)), strong = true))
                add(TableRow(stringResource(R.string.awake), listOf(f.pct(s.awakePct, 1), f.mah(m(s.awakeMah)), f.duration(s.awakeMs)), t.heat, indent = true))
                add(TableRow(stringResource(R.string.deep_sleep), listOf(f.pct(s.sleepPct, 1), f.mah(m(s.sleepMah)), f.duration(s.sleepMs)), t.sleep, indent = true))
                if (s.gapMs > 5 * 60_000) add(TableRow(stringResource(R.string.not_measured), listOf(f.pct(s.gapPct), f.mah(m(s.gapMah)), f.duration(s.gapMs))))
            },
        )
    }
}

@Composable
fun UsageSpeed(s: Session) {
    val f = LocalFmt.current
    val t = LocalTones.current
    Panel(stringResource(R.string.drain_speed_title)) {
        DataTable(
            listOf(
                TableRow(stringResource(R.string.use_mixed), listOf(f.ma(avgMa(s.onMah + s.offMah, s.activeMs, s.measured)), f.pctH(rate(s.onPct + s.offPct, s.activeMs))), strong = true),
                TableRow(stringResource(R.string.screen_on), listOf(f.ma(avgMa(s.onMah, s.onMs, s.measured)), f.pctH(rate(s.onPct, s.onMs))), t.drain),
                TableRow(stringResource(R.string.screen_off), listOf(f.ma(avgMa(s.offMah, s.offMs, s.measured)), f.pctH(rate(s.offPct, s.offMs))), strong = true),
                TableRow(stringResource(R.string.awake), listOf(f.ma(avgMa(s.awakeMah, s.awakeMs, s.measured)), f.pctH(rate(s.awakePct, s.awakeMs))), t.heat, indent = true),
                TableRow(stringResource(R.string.deep_sleep), listOf(f.ma(avgMa(s.sleepMah, s.sleepMs, s.measured)), f.pctH(rate(s.sleepPct, s.sleepMs))), t.sleep, indent = true),
            ),
        )
    }
}

@Composable
fun SleepCard(s: Session) {
    val f = LocalFmt.current
    val t = LocalTones.current
    Panel(stringResource(R.string.sleep_title), note = stringResource(R.string.sleep_note)) {
        if (s.offMs < 60_000) return@Panel Muted(stringResource(R.string.sleep_wait))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(f.pct(s.sleepShare * 100), style = Figures.large)
            Spacer(Modifier.width(10.dp))
            Muted(stringResource(R.string.sleep_of, f.duration(s.sleepMs), f.duration(s.offMs)), Modifier.padding(bottom = 6.dp))
        }
        Gap(10.dp)
        SplitBar(listOf(s.sleepMs.toDouble() to t.sleep, s.awakeMs.toDouble() to t.heat), stringResource(R.string.sleep_title))
        Legend(listOf(stringResource(R.string.deep_sleep) to t.sleep, stringResource(R.string.awake) to t.heat))
    }
}

@Composable
private fun SinceFullCard(all: List<Session>, s: Settings) {
    val f = LocalFmt.current
    val goal = if (s.alarmOn) minOf(s.target, 95) - 1 else 95
    val x = Insights.sinceFull(all, goal, System.currentTimeMillis())
    val week = Insights.rates(all.filter { it.endTime > System.currentTimeMillis() - 7 * 86_400_000L })
    if (x == null && week.screenPerFullMs == null) return
    Panel(stringResource(R.string.since_full_title), note = x?.let { stringResource(R.string.since_full_note, f.pct(it.level), f.dateTime(it.start)) }) {
        if (x != null) Stats {
            Stat(stringResource(R.string.screen_time), f.duration(x.screenMs))
            Stat(stringResource(R.string.used_title), f.pct(x.usedPct))
            Stat(stringResource(R.string.time_passed), f.duration(x.elapsedMs))
            if (x.addedPct > 0) Stat(stringResource(R.string.topped_up), f.pct(x.addedPct))
        }
        week.screenPerFullMs?.let {
            if (x != null) Gap(12.dp)
            Text(stringResource(R.string.screen_per_full, f.duration(it)), style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun UpdateEffectCard(c: Comparison) {
    val f = LocalFmt.current
    val t = LocalTones.current
    Panel(stringResource(R.string.os_update_title), note = stringResource(R.string.os_update_note, f.date(c.update.time))) {
        DataTable(
            listOf(
                TableRow(stringResource(R.string.screen_on), listOf(f.pctH(c.before.onPctH), f.pctH(c.after.onPctH)), t.drain),
                TableRow(stringResource(R.string.screen_off), listOf(f.pctH(c.before.offPctH), f.pctH(c.after.offPctH)), t.sleep),
                TableRow(stringResource(R.string.screen_full_short), listOf(f.duration(c.before.screenPerFullMs), f.duration(c.after.screenPerFullMs))),
            ),
            listOf(stringResource(R.string.before), stringResource(R.string.after)),
        )
        Gap(6.dp)
        Muted(stringResource(R.string.range, c.update.from, c.update.to))
    }
}

data class AppLabel(val name: String, val icon: ImageBitmap?)

@Composable
fun appLabel(pkg: String): AppLabel {
    val context = LocalContext.current
    val state by produceState(AppLabel(pkg, null), pkg) { value = withContext(Dispatchers.IO) { loadLabel(context, pkg) } }
    return state
}

private fun loadLabel(context: Context, pkg: String): AppLabel {
    val pm = context.packageManager
    return try {
        val info = pm.getApplicationInfo(pkg, 0)
        AppLabel(pm.getApplicationLabel(info).toString(), pm.getApplicationIcon(info).toBitmap(96, 96).asImageBitmap())
    } catch (_: PackageManager.NameNotFoundException) {
        AppLabel(pkg, null)
    }
}

fun Context.openUsageAccess() {
    val direct = Intent(SystemSettings.ACTION_USAGE_ACCESS_SETTINGS, "package:$packageName".toUri())
    if (!launchSafely(direct)) launchSafely(Intent(SystemSettings.ACTION_USAGE_ACCESS_SETTINGS))
}

private enum class AppSort { MAH, SPEED, TIME }

@Composable
fun AppsCard(vm: MainViewModel, s: Settings, session: Session) {
    val context = LocalContext.current
    val f = LocalFmt.current
    val allowed = onResume { AppUsageTracker.hasAccess(context) }
    var week by rememberSaveable { mutableStateOf(false) }
    var sort by rememberSaveable { mutableStateOf(AppSort.MAH) }
    var all by rememberSaveable { mutableStateOf(false) }
    Panel(stringResource(R.string.apps_title), note = stringResource(R.string.apps_note)) {
        if (!s.trackApps) {
            Button({ vm.edit { it.copy(trackApps = true) } }) { Text(stringResource(R.string.turn_on)) }
            return@Panel
        }
        if (!allowed) {
            Muted(stringResource(R.string.apps_permission))
            Gap(12.dp)
            Button({ context.openUsageAccess() }) { Text(stringResource(R.string.grant_access)) }
            return@Panel
        }
        val since = remember { System.currentTimeMillis() - 7 * 86_400_000L }
        val source = remember(week, session.id) { if (week) vm.app.dao.usageSince(since) else vm.app.dao.usageOf(session.id) }
        val list by source.collectAsStateWithLifecycle(emptyList())
        Chips(listOf(false to stringResource(R.string.this_session), true to stringResource(R.string.last_7_days)), week) { week = it }
        Chips(
            listOf(AppSort.MAH to stringResource(R.string.battery_used), AppSort.SPEED to stringResource(R.string.drain_speed), AppSort.TIME to stringResource(R.string.screen_time)), sort,
        ) { sort = it }
        fun speed(a: AppTotal) = a.mah / (a.foregroundMs / 3_600_000.0)
        val rows = list.filter { it.foregroundMs >= 10_000 }.sortedByDescending {
            when (sort) {
                AppSort.MAH -> if (session.measured) it.mah else it.foregroundMs.toDouble()
                AppSort.SPEED -> if (it.foregroundMs >= 60_000) speed(it) else 0.0
                AppSort.TIME -> it.foregroundMs.toDouble()
            }
        }
        if (rows.isEmpty()) return@Panel Muted(stringResource(R.string.apps_wait), Modifier.padding(top = 8.dp))
        fun key(a: AppTotal) = when (sort) { AppSort.MAH -> a.mah; AppSort.SPEED -> speed(a); AppSort.TIME -> a.foregroundMs.toDouble() }
        val top = rows.maxOf(::key).coerceAtLeast(0.001)
        val visible = if (all) rows else rows.take(6)
        visible.forEach { a ->
            val label = appLabel(a.pkg)
            Row(Modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                val icon = label.icon
                if (icon != null) Image(icon, null, Modifier.size(36.dp)) else Spacer(Modifier.size(36.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row {
                        Text(label.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                        Spacer(Modifier.width(8.dp))
                        Text(if (sort == AppSort.SPEED) f.ma(speed(a)) else if (sort == AppSort.TIME) f.duration(a.foregroundMs) else f.mah(a.mah), style = Figures.row)
                    }
                    Gap(5.dp)
                    Meter((key(a) / top).toFloat(), LocalTones.current.drain)
                    Gap(3.dp)
                    Text(
                        if (sort == AppSort.TIME) f.mah(a.mah) else stringResource(R.string.on_screen_for, f.duration(a.foregroundMs)),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (rows.size > 6) TextAction(if (all) stringResource(R.string.less) else stringResource(R.string.show_all, rows.size)) { all = !all }
    }
}

@Composable
private fun AverageCard(p: UsageProfile) {
    val f = LocalFmt.current
    val t = LocalTones.current
    Panel(stringResource(R.string.average_title), note = stringResource(if (p.rough) R.string.rough_note else R.string.based_week)) {
        DataTable(
            listOf(
                TableRow(stringResource(R.string.use_mixed), listOf(f.pctH(p.mixedPctH), f.ma(p.mixedMa)), strong = true),
                TableRow(stringResource(R.string.screen_on), listOf(f.pctH(p.onPctH), f.ma(p.onMa)), t.drain),
                TableRow(stringResource(R.string.screen_off), listOf(f.pctH(p.offPctH), f.ma(p.offMa)), t.sleep),
            ),
        )
        Gap(8.dp)
        Muted(stringResource(R.string.average_basis, f.pct(p.onPct), f.duration(p.onMs), f.pct(p.offPct), f.duration(p.offMs)))
    }
}

@Composable
private fun FullBatteryCard(p: UsageProfile) {
    val f = LocalFmt.current
    Panel(stringResource(R.string.full_battery_title), note = stringResource(R.string.full_battery_note)) {
        Stats {
            Stat(stringResource(R.string.use_mixed), f.duration(p.remainingMs(100, p.mixedPctH)))
            Stat(stringResource(R.string.screen_on), f.duration(p.remainingMs(100, p.onPctH)))
            Stat(stringResource(R.string.screen_off), f.duration(p.remainingMs(100, p.offPctH)))
        }
    }
}

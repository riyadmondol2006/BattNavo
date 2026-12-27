package com.riyadm.BattNavo.ui.screens

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.BattNavo.R
import com.riyadm.BattNavo.core.ChargeClass
import com.riyadm.BattNavo.core.Health
import com.riyadm.BattNavo.core.Insights
import com.riyadm.BattNavo.core.Session
import com.riyadm.BattNavo.core.Validity
import com.riyadm.BattNavo.core.Wear
import com.riyadm.BattNavo.data.Settings
import com.riyadm.BattNavo.monitor.Live
import com.riyadm.BattNavo.ui.LocalFmt
import com.riyadm.BattNavo.ui.MainViewModel
import com.riyadm.BattNavo.ui.components.CardGrid
import com.riyadm.BattNavo.ui.components.DataTable
import com.riyadm.BattNavo.ui.components.Gap
import com.riyadm.BattNavo.ui.components.Meter
import com.riyadm.BattNavo.ui.components.Muted
import com.riyadm.BattNavo.ui.components.Panel
import com.riyadm.BattNavo.ui.components.Screen
import com.riyadm.BattNavo.ui.components.Stat
import com.riyadm.BattNavo.ui.components.Stats
import com.riyadm.BattNavo.ui.components.StepSlider
import com.riyadm.BattNavo.ui.components.TableRow
import com.riyadm.BattNavo.ui.components.TextAction
import com.riyadm.BattNavo.ui.components.Tip
import com.riyadm.BattNavo.ui.components.card
import com.riyadm.BattNavo.ui.theme.Figures
import com.riyadm.BattNavo.ui.theme.LocalTones
import kotlin.math.roundToInt

fun rate(pct: Double, ms: Long): Double? = if (ms > 120_000) pct / (ms / 3_600_000.0) else null
fun avgMa(mah: Double, ms: Long, measured: Boolean): Double? = if (measured && ms > 60_000) mah / (ms / 3_600_000.0) else null

@Composable
fun ChargeScreen(vm: MainViewModel, s: Settings, go: (String) -> Unit) {
    val live by vm.live.collectAsStateWithLifecycle()
    val sessions by vm.sessions.collectAsStateWithLifecycle()
    val l = live
    val charging = l?.now?.charging == true
    val shown = if (charging) l!!.session else sessions?.firstOrNull { it.charging && it.levelDelta > 0 }
    Screen(stringResource(R.string.tab_charge)) { pad ->
        CardGrid(pad) {
            card("alarm") { AlarmCard(vm, s, if (charging) l!!.now.level else null) }
            if (shown == null) {
                card("empty") { Panel(stringResource(R.string.charge_empty_title)) { Muted(stringResource(R.string.charge_empty_text)) } }
            } else {
                if (charging) card("status") { StatusCard(l!!) }
                if (charging && !l!!.full && !l.held) card("times") { Panel(stringResource(R.string.time_charge_title)) { ChargeTimes(l, s) } }
                card("totals") { ChargeTotals(shown, charging) }
                card("speed") { ChargeSpeed(shown, l.takeIf { charging }) }
                card("wear") { WearCard(shown, s) }
                card("capacity") { CapacityCard(shown, s, go) }
            }
            if (!s.plugOn) card("plug") { Panel(stringResource(R.string.plug_title), onClick = { go("plug") }) { Muted(stringResource(R.string.plug_note)) } }
            tip(vm, s, "charger", R.string.tip_charger_title, R.string.tip_charger)
            tip(vm, s, "chargetime", R.string.tip_chargetime_title, R.string.tip_chargetime)
            tip(vm, s, "really_full", R.string.tip_full_title, R.string.tip_full)
        }
    }
}

fun androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope.tip(vm: MainViewModel, s: Settings, id: String, title: Int, text: Int) {
    if (id !in s.hiddenTips) card("tip_$id") {
        Tip(stringResource(text), { vm.edit { it.copy(hiddenTips = it.hiddenTips + id) } }, stringResource(title))
    }
}

/** The charge alarm, with what the chosen limit costs or saves in battery wear. */
@Composable
fun AlarmCard(vm: MainViewModel, s: Settings, level: Int?) {
    val f = LocalFmt.current
    val t = LocalTones.current
    val label = stringResource(R.string.alarm_title)
    var pos by remember(s.target) { mutableFloatStateOf(s.target.toFloat()) }
    val target = pos.roundToInt()
    Panel(
        label,
        action = { Switch(s.alarmOn, { on -> vm.edit { it.copy(alarmOn = on) } }, Modifier.semantics { contentDescription = label }) },
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(f.pct(target), style = Figures.large, color = if (s.alarmOn) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline)
        }
        val slider = stringResource(R.string.alarm_slider, f.pct(target))
        StepSlider(pos, { pos = it }, 50f..100f, 49, label, slider, Modifier.fillMaxWidth(), s.alarmOn) { v -> vm.edit { it.copy(target = v.roundToInt()) } }
        if (s.alarmOn) {
            val gain = Wear.lifespanGain(target)
            if (gain >= 0.05) Text(stringResource(R.string.alarm_gain, f.num(1 + gain, 1)), style = MaterialTheme.typography.bodyLarge, color = t.charge)
            else Text(stringResource(R.string.alarm_no_gain), style = MaterialTheme.typography.bodyLarge, color = t.drain)
            Gap(4.dp)
            val from = level?.takeIf { it < target } ?: 20
            if (level != null || s.plugOn) {
                var skipped by remember { mutableStateOf(vm.app.monitor.skipping) }
                TextAction(if (skipped) stringResource(R.string.skip_active) else stringResource(R.string.alert_target_skip), enabled = !skipped) {
                    vm.app.monitor.skipAlarmThisCharge()
                    skipped = true
                }
            }
            Muted(stringResource(R.string.alarm_cost, f.pct(from), f.pct(target), f.cycles(Wear.cycles(from, target))))
        } else Muted(stringResource(R.string.alarm_off))
        Gap(10.dp)
        Muted(stringResource(R.string.alarm_note))
    }
}

@Composable
private fun StatusCard(l: Live) {
    val f = LocalFmt.current
    val t = LocalTones.current
    val now = l.now
    Panel(stringResource(R.string.status_title), note = stringResource(R.string.since, f.dateTime(l.session.startTime))) {
        val watts = now.powerW ?: 0.0
        if (watts > 0.5 && now.level < 80) {
            Text(stringResource(className(Insights.classify(watts))), style = MaterialTheme.typography.titleMedium, color = t.charge)
            Gap(8.dp)
        }
        Gauge(stringResource(R.string.current), f.ma(now.currentMa), ((now.currentMa ?: 0.0) / 5000).toFloat(), t.charge)
        Gauge(stringResource(R.string.power_in), f.watts(now.powerW), (watts / 30).toFloat(), t.charge)
        val pctH = now.currentMa?.let { if (l.capacityMah > 0) it / l.capacityMah * 100 else null }
        Gauge(stringResource(R.string.speed_now), f.pctH(pctH), ((pctH ?: 0.0) / 120).toFloat(), t.charge)
        Gauge(stringResource(R.string.voltage), f.volts(now.voltageMv), (now.voltageMv - 3000) / 1500f, t.sleep)
        Gauge(stringResource(R.string.temperature), f.temp(now.tempC), (now.tempC - 15) / 35f, if (now.tempC >= 40) t.heat else t.drain)
    }
}

private fun className(c: ChargeClass) = when (c) {
    ChargeClass.SLOW -> R.string.class_slow
    ChargeClass.NORMAL -> R.string.class_normal
    ChargeClass.FAST -> R.string.class_fast
    ChargeClass.RAPID -> R.string.class_rapid
}

@Composable
fun Gauge(label: String, value: String, fraction: Float, color: androidx.compose.ui.graphics.Color) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = Figures.row)
    }
    Gap(6.dp)
    Meter(fraction, color)
    Gap(12.dp)
}

@Composable
private fun ChargeTotals(s: Session, now: Boolean) {
    val f = LocalFmt.current
    val t = LocalTones.current
    Panel(
        stringResource(if (now) R.string.charged_title else R.string.charged_last),
        note = stringResource(R.string.range_levels, f.pct(s.startLevel), f.pct(s.endLevel), f.duration(s.spanMs)),
    ) {
        DataTable(
            listOf(
                TableRow(stringResource(R.string.total), listOf(f.pct(s.levelDelta), f.mah(s.totalMah.takeIf { s.measured }), f.duration(s.spanMs)), strong = true),
                TableRow(stringResource(R.string.screen_on), listOf(f.pct(s.onPct), f.mah(s.onMah.takeIf { s.measured }), f.duration(s.onMs)), t.drain),
                TableRow(stringResource(R.string.screen_off), listOf(f.pct(s.offPct), f.mah(s.offMah.takeIf { s.measured }), f.duration(s.offMs)), t.sleep),
            ),
        )
    }
}

@Composable
private fun ChargeSpeed(s: Session, l: Live?) {
    val f = LocalFmt.current
    val t = LocalTones.current
    val rows = buildList {
        if (l != null) add(
            TableRow(stringResource(R.string.right_now), listOf(f.ma(l.now.currentMa), f.pctH(l.now.currentMa?.let { if (l.capacityMah > 0) it / l.capacityMah * 100 else null })), strong = true),
        )
        add(TableRow(stringResource(R.string.average), listOf(f.ma(avgMa(s.onMah + s.offMah, s.activeMs, s.measured)), f.pctH(rate(s.levelDelta.toDouble(), s.spanMs))), strong = true))
        add(TableRow(stringResource(R.string.screen_on), listOf(f.ma(avgMa(s.onMah, s.onMs, s.measured)), f.pctH(rate(s.onPct, s.onMs))), t.drain))
        add(TableRow(stringResource(R.string.screen_off), listOf(f.ma(avgMa(s.offMah, s.offMs, s.measured)), f.pctH(rate(s.offPct, s.offMs))), t.sleep))
    }
    Panel(stringResource(R.string.speed_title)) {
        DataTable(rows)
        Gap(12.dp)
        Stats {
            Stat(stringResource(R.string.peak_power), f.watts((s.peakMw / 1000).takeIf { s.measured }), style = Figures.small)
            Stat(stringResource(R.string.energy), stringResource(R.string.unit_wh, f.num(s.energyMwh / 1000, 1)), style = Figures.small)
            Stat(stringResource(R.string.max_temp), f.temp(s.maxTempC), style = Figures.small)
        }
    }
}

@Composable
fun WearCard(s: Session, settings: Settings) {
    val f = LocalFmt.current
    val t = LocalTones.current
    val stress = Wear.stressOf(s, settings.designMah.toDouble())
    val wear = Wear.cycles(s.startLevel, s.endLevel) * stress
    val eff = Wear.efficiency(s.startLevel, s.endLevel) / stress
    var more by remember { mutableStateOf(false) }
    Panel(stringResource(R.string.wear_title)) {
        Stats {
            Stat(stringResource(R.string.wear_label), f.cycles(wear))
            Stat(stringResource(R.string.efficiency), f.pct(eff * 100), color = if (eff >= 1.4) t.charge else if (eff < 0.8) t.drain else MaterialTheme.colorScheme.onSurface)
            Stat(stringResource(R.string.score), stringResource(R.string.score_of, f.num(Wear.score(eff), 1)))
        }
        if (stress >= 1.05) {
            Gap(10.dp)
            Text(stringResource(R.string.wear_extra, f.pct((stress - 1) * 100)), style = MaterialTheme.typography.bodyMedium, color = t.drain)
        }
        if (more) {
            Gap(10.dp)
            Muted(stringResource(R.string.wear_explain, f.pct(s.startLevel), f.pct(s.endLevel), f.cycles(wear), f.pct(s.levelDelta), f.pct(eff * 100)))
        }
        TextAction(stringResource(if (more) R.string.less else R.string.how_it_works)) { more = !more }
    }
}

@Composable
fun validityText(v: Validity): String = stringResource(
    when (v) {
        Validity.VALID -> R.string.valid_ok
        Validity.OLD_BATTERY -> R.string.valid_old
        Validity.OPEN -> R.string.valid_open
        Validity.TOO_SHORT -> R.string.valid_short
        Validity.NO_CURRENT -> R.string.valid_no_current
        Validity.GAP -> R.string.valid_gap
        Validity.OUTLIER_HIGH -> R.string.valid_high
        Validity.OUTLIER_LOW -> R.string.valid_low
        Validity.EXCLUDED -> R.string.valid_excluded
        Validity.NOT_CHARGE -> R.string.valid_not_charge
    },
)

@Composable
private fun CapacityCard(x: Session, s: Settings, go: (String) -> Unit) {
    val f = LocalFmt.current
    val cap = Health.capacityOf(x).takeIf { x.levelDelta >= 5 }
    Panel(stringResource(R.string.capacity_title), note = stringResource(R.string.capacity_note), onClick = { go("health") }) {
        Stats {
            Stat(stringResource(R.string.estimated), f.mah(cap))
            Stat(stringResource(R.string.design), f.mah(s.designMah.toDouble().takeIf { it > 0 }))
        }
        Gap(8.dp)
        Muted(if (cap == null && x.measured) stringResource(R.string.capacity_wait) else validityText(Health.validity(x, s.rules)))
    }
}

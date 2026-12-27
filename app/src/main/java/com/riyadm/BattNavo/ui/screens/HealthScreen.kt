package com.riyadm.BattNavo.ui.screens

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.BattNavo.R
import com.riyadm.BattNavo.core.Confidence
import com.riyadm.BattNavo.core.CycleReport
import com.riyadm.BattNavo.core.CycleSource
import com.riyadm.BattNavo.core.HealthSummary
import com.riyadm.BattNavo.core.Insights
import com.riyadm.BattNavo.core.Method
import com.riyadm.BattNavo.core.Session
import com.riyadm.BattNavo.core.Verdict
import com.riyadm.BattNavo.core.Wear
import com.riyadm.BattNavo.data.Settings
import com.riyadm.BattNavo.monitor.ReportCard
import com.riyadm.BattNavo.ui.LocalFmt
import com.riyadm.BattNavo.ui.MainViewModel
import com.riyadm.BattNavo.ui.components.CardGrid
import com.riyadm.BattNavo.ui.components.Chips
import com.riyadm.BattNavo.ui.components.Gap
import com.riyadm.BattNavo.ui.components.Legend
import com.riyadm.BattNavo.ui.components.Line
import com.riyadm.BattNavo.ui.components.LineChart
import com.riyadm.BattNavo.ui.components.LinkRow
import com.riyadm.BattNavo.ui.components.Meter
import com.riyadm.BattNavo.ui.components.Muted
import com.riyadm.BattNavo.ui.components.Panel
import com.riyadm.BattNavo.ui.components.Screen
import com.riyadm.BattNavo.ui.components.Stat
import com.riyadm.BattNavo.ui.components.Stats
import com.riyadm.BattNavo.ui.components.TextAction
import com.riyadm.BattNavo.ui.components.card
import com.riyadm.BattNavo.ui.theme.Figures
import com.riyadm.BattNavo.ui.theme.LocalTones
import kotlin.math.abs

private enum class Span(val days: Int, val label: Int) {
    MONTH(30, R.string.span_month), QUARTER(91, R.string.span_quarter), YEAR(365, R.string.span_year), ALL(0, R.string.span_all)
}

@Composable
fun HealthScreen(vm: MainViewModel, s: Settings, go: (String) -> Unit) {
    val health by vm.health.collectAsStateWithLifecycle()
    val sessions by vm.sessions.collectAsStateWithLifecycle()
    val lastFull by vm.lastFull.collectAsStateWithLifecycle(null)
    val cycles by vm.cycles.collectAsStateWithLifecycle()
    val gauge by vm.gauge.collectAsStateWithLifecycle(null)
    var editing by rememberSaveable { mutableStateOf(false) }
    var replacing by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val f = LocalFmt.current
    if (editing) CapacityDialog(vm, s) { editing = false }
    if (replacing) AlertDialog(
        { replacing = false }, title = { Text(stringResource(R.string.replaced_title)) }, text = { Text(stringResource(R.string.replaced_text)) },
        confirmButton = { TextButton({ vm.editMeasurement { it.copy(batterySince = System.currentTimeMillis()) }; replacing = false }) { Text(stringResource(R.string.start_fresh)) } },
        dismissButton = { TextButton({ replacing = false }) { Text(stringResource(R.string.cancel)) } },
    )
    Screen(stringResource(R.string.tab_health)) { pad ->
        CardGrid(pad) {
            val h = health ?: return@CardGrid
            card("health") { HealthCard(h, s, vm.quickEstimate(s), gauge) { editing = true } }
            cycles?.let { c -> card("cycles") { CycleCard(vm, s, c) } }
            card("capacity") { CapacityChart(h, s, go) }
            card("wear") { WearChart(sessions.orEmpty().filter { it.charging }, s.designMah.toDouble()) }
            card("full") { LastFullCard(lastFull) }
            card("more") {
                Panel(stringResource(R.string.health_more)) {
                    LinkRow(stringResource(R.string.facts_title), stringResource(R.string.facts_note)) { go("battery") }
                    if (h.capacityMah != null) LinkRow(stringResource(R.string.share_report), stringResource(R.string.share_report_note)) {
                        ReportCard.share(context, f, h, vm.live.value?.profile, vm.live.value?.now?.cycleCount, s)
                    }
                    if (s.batterySince == 0L) LinkRow(stringResource(R.string.replaced_title), stringResource(R.string.replaced_note)) { replacing = true }
                    else LinkRow(stringResource(R.string.replaced_title), stringResource(R.string.replaced_since, f.date(s.batterySince))) { vm.editMeasurement { it.copy(batterySince = 0) } }
                    LinkRow(stringResource(R.string.dual_title), stringResource(R.string.dual_hint)) { go("calibrate") }
                }
            }
            tip(vm, s, "health", R.string.tip_health_title, R.string.tip_health)
        }
    }
}

@Composable
private fun HealthCard(h: HealthSummary, s: Settings, quickMah: Double?, gaugeMah: Double?, edit: () -> Unit) {
    val f = LocalFmt.current
    val t = LocalTones.current
    Panel(stringResource(R.string.health_title)) {
        val cap = h.capacityMah
        if (cap == null) {
            Muted(stringResource(R.string.health_empty))
            if (quickMah != null) {
                Gap(12.dp)
                Text(stringResource(R.string.health_quick, f.mah(quickMah)), style = MaterialTheme.typography.bodyLarge)
            }
        } else {
            val pct = h.percent
            if (pct != null) {
                val shown = pct.coerceAtMost(100.0)
                Text(f.pct(shown), style = Figures.hero, color = if (shown >= 80) t.charge else if (shown >= 65) t.drain else t.heat)
                Gap(6.dp)
                Meter((shown / 100).toFloat(), if (shown >= 80) t.charge else if (shown >= 65) t.drain else t.heat)
                Gap(12.dp)
                if (!h.provisional) {
                    Text(
                        stringResource(
                            when (Insights.verdict(shown)) {
                                Verdict.LIKE_NEW -> R.string.verdict_new
                                Verdict.GOOD -> R.string.verdict_good
                                Verdict.WORN -> R.string.verdict_worn
                                Verdict.REPLACE -> R.string.verdict_replace
                            },
                        ),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Gap(4.dp)
                }
            }
            Text(
                stringResource(if (h.provisional) R.string.health_provisional else R.string.health_range, f.mah(h.lowMah), f.mah(h.highMah)),
                style = MaterialTheme.typography.bodyLarge,
            )
            Gap(4.dp)
            Muted(
                stringResource(
                    when (h.confidence) {
                        Confidence.HIGH -> R.string.confidence_high
                        Confidence.MEDIUM -> R.string.confidence_medium
                        else -> R.string.confidence_low
                    },
                ),
            )
            Muted(pluralStringResource(R.plurals.health_basis, h.sessionsUsed, h.sessionsUsed, f.mah(h.chargedMah)))
        }
        if (gaugeMah != null) {
            Gap(6.dp)
            Muted(stringResource(R.string.gauge_says, f.mah(gaugeMah) + if (s.designMah > 0) " (" + f.pct(gaugeMah / s.designMah * 100) + ")" else ""))
        }
        Gap(14.dp)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Stat(stringResource(R.string.estimated), f.mah(cap), Modifier.weight(1f), style = Figures.small)
            Stat(stringResource(R.string.design), f.mah(s.designMah.toDouble().takeIf { it > 0 }), Modifier.weight(1f), style = Figures.small)
        }
        TextAction(stringResource(R.string.set_design), onClick = edit)
    }
}

/** Full-charge equivalents over the whole life of the battery. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CycleCard(vm: MainViewModel, s: Settings, c: CycleReport) {
    val f = LocalFmt.current
    var picking by rememberSaveable { mutableStateOf(false) }
    val since = remember(s.inUseSince) { vm.inServiceSince(s) }
    Panel(stringResource(R.string.cycle_count), note = stringResource(R.string.cycle_note)) {
        val total = c.total
        if (total != null) {
            Text((if (c.source == CycleSource.ESTIMATE) "≈ " else "") + f.num(total), style = Figures.large)
            Gap(4.dp)
        }
        Muted(
            when (c.source) {
                CycleSource.PHONE -> stringResource(R.string.cycle_phone)
                CycleSource.ESTIMATE -> stringResource(R.string.cycle_estimate, f.date(if (s.batterySince > 0) s.batterySince else since))
                CycleSource.NONE -> stringResource(R.string.cycle_wait)
            },
        )
        Gap(12.dp)
        Stats {
            Stat(stringResource(R.string.cycles_seen), f.num(c.seen, if (c.seen < 1) 2 else 1), style = Figures.small)
            c.perDay?.let {
                Stat(stringResource(R.string.per_day), f.num(it, 2), style = Figures.small)
                Stat(stringResource(R.string.per_year), f.num(it * 365), style = Figures.small)
            }
        }
        if (c.source != CycleSource.PHONE && s.batterySince == 0L) LinkRow(stringResource(R.string.in_use_since), value = if (since > 0) f.date(since) else stringResource(R.string.not_set)) { picking = true }
    }
    if (picking) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = since.takeIf { it > 0 },
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= System.currentTimeMillis()
            },
        )
        DatePickerDialog(
            { picking = false },
            confirmButton = { TextButton({ state.selectedDateMillis?.let { d -> vm.edit { it.copy(inUseSince = d) } }; picking = false }) { Text(stringResource(R.string.save)) } },
            dismissButton = { TextButton({ picking = false }) { Text(stringResource(R.string.cancel)) } },
        ) { DatePicker(state) }
    }
}

@Composable
fun CapacityDialog(vm: MainViewModel, s: Settings, close: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(if (s.designMah > 0) s.designMah.toString() else "") }
    val value = text.toIntOrNull()
    val ok = value != null && value in 500..40_000
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.design)) },
        text = {
            OutlinedTextField(
                text, { text = it.filter(Char::isDigit).take(5) }, singleLine = true, isError = text.isNotEmpty() && !ok,
                label = { Text(stringResource(R.string.design_label)) }, supportingText = { Text(stringResource(R.string.design_help)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
        },
        confirmButton = {
            TextButton({ vm.editMeasurement { it.copy(designMah = value!!, designByUser = true) }; close() }, enabled = ok) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            TextButton({
                vm.app.reader.designCapacity()?.let { c -> vm.editMeasurement { it.copy(designMah = c, designByUser = false) } }
                close()
            }) { Text(stringResource(R.string.detect)) }
        },
    )
}

@Composable
private fun CapacityChart(h: HealthSummary, s: Settings, go: (String) -> Unit) {
    val f = LocalFmt.current
    val t = LocalTones.current
    var span by rememberSaveable { mutableStateOf(Span.ALL) }
    var picked by rememberSaveable { mutableStateOf<Long?>(null) }
    Panel(stringResource(R.string.capacity_time_title)) {
        Chips(Span.entries.map { it to stringResource(it.label) }, span) { span = it }
        val now = System.currentTimeMillis()
        val points = h.points.filter { span.days == 0 || it.session.startTime > now - span.days * 86_400_000L }
        if (points.size < 2) return@Panel Muted(stringResource(R.string.capacity_time_wait), Modifier.padding(top = 8.dp))
        val lo = points.first().session.startTime.toDouble()
        val hi = points.last().session.startTime.toDouble()
        val sel = points.firstOrNull { it.session.id == picked } ?: points.last()
        val primary = MaterialTheme.colorScheme.primary
        val lines = buildList {
            add(Line(points.map { it.session.startTime.toDouble() to it.capacityMah }, primary.copy(alpha = 0.55f), dots = true, width = 0f))
            add(Line(points.map { it.session.startTime.toDouble() to it.estimateMah }, primary, width = 2.5f))
            h.trend?.takeIf { it.certain }?.let { tr -> add(Line(listOf(lo to tr.at(lo.toLong()), hi to tr.at(hi.toLong())), t.drain, dashed = true)) }
        }
        LineChart(
            lines, lo, hi, { f.num(it) }, { f.moment(it.toLong(), (hi - lo).toLong()) }, stringResource(R.string.capacity_time_title),
            selectedX = sel.session.startTime.toDouble(), spoken = f.date(sel.session.startTime) + ", " + f.mah(sel.capacityMah),
            onPick = { x -> picked = points.minBy { abs(it.session.startTime - x) }.session.id },
        )
        Legend(
            buildList {
                add(stringResource(R.string.estimated) to primary)
                if (h.trend?.certain == true) add(stringResource(R.string.legend_trend) to t.drain)
            },
        )
        Gap(12.dp)
        Muted(f.dateTime(sel.session.startTime) + "  ·  " + stringResource(R.string.range, f.pct(sel.session.startLevel), f.pct(sel.session.endLevel)))
        Gap(6.dp)
        Stats {
            Stat(stringResource(R.string.this_charge), f.mah(sel.capacityMah), style = Figures.small)
            Stat(stringResource(R.string.estimated), f.mah(sel.estimateMah), style = Figures.small)
            if (s.designMah > 0) Stat(stringResource(R.string.health_title), f.pct(sel.estimateMah / s.designMah * 100), style = Figures.small)
        }
        Gap(8.dp)
        Muted(
            stringResource(
                when (sel.method) {
                    Method.FULL -> R.string.method_full
                    Method.LEVEL -> R.string.method_level
                    Method.SPAN -> R.string.method_span
                },
            ),
        )
        h.trend?.let { tr ->
            Gap(12.dp)
            if (!tr.certain) return@let Muted(stringResource(R.string.loss_none))
            Stats {
                val year = tr.perYear
                Stat(stringResource(R.string.loss_year), if (s.designMah > 0) f.pct(-year / s.designMah * 100, 1) else f.mah(-year), style = Figures.small)
                val ahead = now + 365L * 86_400_000
                Stat(stringResource(R.string.predicted_on, f.date(ahead)), if (s.designMah > 0) f.pct((tr.at(ahead) / s.designMah * 100).coerceIn(0.0, 100.0)) else f.mah(tr.at(ahead)), style = Figures.small)
            }
        }
        TextAction(stringResource(R.string.open_session)) { go("session/${sel.session.id}") }
    }
}

@Composable
private fun WearChart(charges: List<Session>, designMah: Double) {
    val f = LocalFmt.current
    val t = LocalTones.current
    var span by rememberSaveable { mutableStateOf(Span.QUARTER) }
    var picked by rememberSaveable { mutableStateOf<Long?>(null) }
    Panel(stringResource(R.string.wear_chart_title), note = stringResource(R.string.wear_chart_note)) {
        Chips(Span.entries.map { it to stringResource(it.label) }, span) { span = it }
        val now = System.currentTimeMillis()
        val list = remember(charges, span) {
            var sum = 0.0
            charges.filter { it.levelDelta > 0 && (span.days == 0 || it.startTime > now - span.days * 86_400_000L) }.sortedBy { it.startTime }
                .map { s -> sum += Wear.of(s, designMah); s to sum }
        }
        if (list.isEmpty()) return@Panel Muted(stringResource(R.string.wear_wait), Modifier.padding(top = 8.dp))
        val lo = list.first().first.startTime
        val hi = maxOf(list.last().first.endTime, lo + 60_000)
        val sel = list.firstOrNull { it.first.id == picked } ?: list.last()
        val total = list.last().second
        val days = ((now - lo) / 86_400_000.0).coerceAtLeast(1.0)
        val digits = if (total < 0.4) 2 else if (total < 4) 1 else 0
        LineChart(
            listOf(Line(listOf(lo.toDouble() to 0.0) + list.map { it.first.endTime.toDouble() to it.second }, t.drain, fill = true)),
            lo.toDouble(), hi.toDouble(), { f.num(it, digits) }, { f.moment(it.toLong(), hi - lo) }, stringResource(R.string.wear_chart_title),
            includeZero = true, selectedX = sel.first.endTime.toDouble(), spoken = f.date(sel.first.endTime) + ", " + f.cycles(sel.second), onPick = { x -> picked = list.minBy { abs(it.first.endTime - x) }.first.id },
        )
        Gap(12.dp)
        Stats {
            Stat(stringResource(R.string.total), f.cycles(total), style = Figures.small)
            Stat(stringResource(R.string.per_day), f.num(total / days, 2), style = Figures.small)
        }
        Gap(10.dp)
        val x = sel.first
        Muted(stringResource(R.string.wear_selected, f.dateTime(x.startTime), f.pct(x.startLevel), f.pct(x.endLevel), f.cycles(Wear.of(x, designMah))))
    }
}

@Composable
private fun LastFullCard(s: Session?) {
    val f = LocalFmt.current
    Panel(stringResource(R.string.last_full_title)) {
        if (s == null) Muted(stringResource(R.string.last_full_none)) else {
            val days = ((System.currentTimeMillis() - (s.fullTime ?: s.endTime)) / 86_400_000L).toInt()
            Row(verticalAlignment = Alignment.Bottom) {
                Text(pluralStringResource(R.plurals.days_ago, days, days), style = Figures.medium)
                Spacer(Modifier.width(10.dp))
                Muted(f.date(s.fullTime ?: s.endTime), Modifier.padding(bottom = 3.dp))
            }
        }
        Gap(10.dp)
        Muted(stringResource(R.string.last_full_note))
    }
}

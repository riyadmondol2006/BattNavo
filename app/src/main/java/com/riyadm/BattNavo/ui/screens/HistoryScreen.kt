package com.riyadm.BattNavo.ui.screens

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.BattNavo.R
import com.riyadm.BattNavo.core.Health
import com.riyadm.BattNavo.core.Period
import com.riyadm.BattNavo.core.Reports
import com.riyadm.BattNavo.core.Sample
import com.riyadm.BattNavo.core.Session
import com.riyadm.BattNavo.core.Validity
import com.riyadm.BattNavo.core.Wear
import com.riyadm.BattNavo.data.Metric
import com.riyadm.BattNavo.data.Settings
import com.riyadm.BattNavo.ui.LocalFmt
import com.riyadm.BattNavo.ui.MainViewModel
import com.riyadm.BattNavo.ui.components.BarChart
import com.riyadm.BattNavo.ui.components.CardGrid
import com.riyadm.BattNavo.ui.components.Chips
import com.riyadm.BattNavo.ui.components.Gap
import com.riyadm.BattNavo.ui.components.Legend
import com.riyadm.BattNavo.ui.components.Line
import com.riyadm.BattNavo.ui.components.LineChart
import com.riyadm.BattNavo.ui.components.Muted
import com.riyadm.BattNavo.ui.components.Panel
import com.riyadm.BattNavo.ui.components.Screen
import com.riyadm.BattNavo.ui.components.Stat
import com.riyadm.BattNavo.ui.components.Stats
import com.riyadm.BattNavo.ui.components.SwitchRow
import com.riyadm.BattNavo.ui.components.TextAction
import com.riyadm.BattNavo.ui.components.card
import com.riyadm.BattNavo.ui.theme.Figures
import com.riyadm.BattNavo.ui.theme.LocalTones
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.WeekFields

private enum class Show { ALL, CHARGE, USE }
private enum class Bars { CHARGED, USED, WEAR, EFFICIENCY, SCREEN }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HistoryScreen(vm: MainViewModel, s: Settings, go: (String) -> Unit) {
    val sessions by vm.sessions.collectAsStateWithLifecycle()
    var show by rememberSaveable { mutableStateOf(Show.ALL) }
    var excluded by rememberSaveable { mutableStateOf(true) }
    var short by rememberSaveable { mutableStateOf(false) }
    Screen(stringResource(R.string.tab_history)) { pad ->
        val dir = LocalLayoutDirection.current
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = pad.calculateStartPadding(dir) + 14.dp, end = pad.calculateEndPadding(dir) + 14.dp,
                top = pad.calculateTopPadding() + 6.dp, bottom = pad.calculateBottomPadding() + 20.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val list = sessions ?: return@LazyColumn
            val wide = Modifier.widthIn(max = 760.dp)
            item("level") { Column(wide) { LevelCard(vm) } }
            item("chart") { Column(wide) { PeriodChart(list, s.designMah.toDouble()) } }
            item("filter") {
                FlowRow(wide.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(show == Show.ALL, { show = Show.ALL }, { Text(stringResource(R.string.filter_all)) })
                    FilterChip(show == Show.CHARGE, { show = Show.CHARGE }, { Text(stringResource(R.string.tab_charge)) })
                    FilterChip(show == Show.USE, { show = Show.USE }, { Text(stringResource(R.string.tab_usage)) })
                    FilterChip(short, { short = !short }, { Text(stringResource(R.string.show_short)) })
                    FilterChip(excluded, { excluded = !excluded }, { Text(stringResource(R.string.show_excluded)) })
                }
            }
            val shown = list.filter {
                (show == Show.ALL || it.charging == (show == Show.CHARGE)) && (it.open || it.levelDelta >= if (short) 1 else 3) &&
                    (excluded || !it.charging || !it.excluded && Health.validity(it, s.rules) !in setOf(Validity.OUTLIER_HIGH, Validity.OUTLIER_LOW))
            }
            if (shown.isEmpty()) item("none") { Column(wide) { Panel { Muted(stringResource(R.string.history_empty)) } } }
            items(shown, key = { it.id }) { x -> SessionRow(x, s, wide) { go("session/${x.id}") } }
        }
    }
}

private const val DAY = 86_400_000L

/** The battery level across sessions, so plugging in does not cut the picture into pieces. */
@Composable
private fun LevelCard(vm: MainViewModel) {
    val f = LocalFmt.current
    val t = LocalTones.current
    var days by rememberSaveable { mutableIntStateOf(1) }
    var at by remember { mutableStateOf<Double?>(null) }
    val since = remember(days) { System.currentTimeMillis() - days * DAY }
    val all by remember(days) { vm.app.dao.samplesFlow(since) }.collectAsStateWithLifecycle(emptyList())
    Panel(stringResource(R.string.level)) {
        Chips(listOf(1 to stringResource(R.string.hours_24), 2 to stringResource(R.string.hours_48), 7 to stringResource(R.string.last_7_days)), days) { days = it; at = null }
        if (all.size < 3) return@Panel Muted(stringResource(R.string.measuring), Modifier.padding(top = 8.dp))
        val points = remember(all) { val n = (all.size / 400).coerceAtLeast(1); all.filterIndexed { i, _ -> i % n == 0 || i == all.lastIndex } }
        fun line(charging: Boolean) = points.mapIndexed { i, x ->
            // Both lines share the point where they meet, otherwise a gap would open at every plug event.
            x.time.toDouble() to x.level.toDouble().takeIf { x.charging == charging || points.getOrNull(i - 1)?.charging == charging }
        }
        val pick = at?.let { a -> points.minBy { kotlin.math.abs(it.time - a) } } ?: points.last()
        LineChart(
            listOf(Line(line(false), t.drain, fill = true), Line(line(true), t.charge, fill = true)),
            since.toDouble(), System.currentTimeMillis().toDouble(), { f.pct(it) }, { if (days == 1) f.time(it.toLong()) else f.shortDate(it.toLong()) },
            stringResource(R.string.level), bounds = 0.0..100.0, selectedX = at, spoken = f.dateTime(pick.time) + ", " + f.pct(pick.level), onPick = { at = it },
        )
        Legend(listOf(stringResource(R.string.tab_charge) to t.charge, stringResource(R.string.state_discharging) to t.drain))
        Gap(8.dp)
        Muted(f.dateTime(pick.time) + "  ·  " + f.pct(pick.level) + "  ·  " + f.watts(pick.powerW?.let { kotlin.math.abs(it) }))
    }
}

@Composable
private fun SessionRow(x: Session, s: Settings, modifier: Modifier, onClick: () -> Unit) {
    val f = LocalFmt.current
    val t = LocalTones.current
    Surface(onClick = onClick, modifier = modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (x.charging) Icons.Rounded.Bolt else Icons.Rounded.PhoneAndroid, stringResource(if (x.charging) R.string.tab_charge else R.string.tab_usage),
                tint = if (x.charging) t.charge else t.drain,
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.range, f.pct(x.startLevel), f.pct(x.endLevel)), style = Figures.small)
                Muted(f.dateTime(x.startTime))
                val counts = x.charging && Health.validity(x, s.rules) == Validity.VALID
                val detail = when {
                    x.excluded -> stringResource(R.string.valid_excluded)
                    !x.charging -> stringResource(R.string.on_screen_for, f.duration(x.onMs))
                    counts -> listOfNotNull(stringResource(R.string.row_capacity, f.mah(Health.capacityOf(x))), x.charger).joinToString("  ·  ")
                    else -> x.charger
                }
                if (detail != null) Text(
                    detail, style = MaterialTheme.typography.bodySmall,
                    color = if (x.excluded) t.heat else if (counts) t.charge else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(f.mah(x.totalMah.takeIf { x.measured }), style = Figures.row)
                Muted(f.duration(x.endTime - x.startTime))
            }
        }
    }
}

@Composable
private fun PeriodChart(sessions: List<Session>, designMah: Double) {
    val f = LocalFmt.current
    val t = LocalTones.current
    var period by rememberSaveable { mutableStateOf(Period.DAY) }
    var bars by rememberSaveable { mutableStateOf(Bars.CHARGED) }
    var picked by rememberSaveable { mutableIntStateOf(-1) }
    val wide = LocalWindowInfo.current.containerDpSize.width >= 600.dp
    val count = when (period) { Period.DAY -> if (wide) 30 else 14; Period.WEEK -> if (wide) 26 else 12; Period.MONTH -> 12 }
    val zone = ZoneId.systemDefault()
    val firstDay = WeekFields.of(f.locale).firstDayOfWeek
    val data = remember(sessions, period, count) { Reports.buckets(sessions, period, count, System.currentTimeMillis(), zone, firstDay, designMah) }
    val sel = if (picked in data.indices) picked else data.lastIndex
    val fmt = remember(period, f.locale) { DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(f.locale, if (period == Period.MONTH) "MMM" else "MMMd"), f.locale) }
    fun label(d: LocalDate) = d.format(fmt)
    Panel(stringResource(R.string.history_chart_title)) {
        Chips(listOf(Period.DAY to stringResource(R.string.daily), Period.WEEK to stringResource(R.string.weekly), Period.MONTH to stringResource(R.string.monthly)), period) { period = it; picked = -1 }
        Chips(
            listOf(
                Bars.CHARGED to stringResource(R.string.charged_title), Bars.USED to stringResource(R.string.used_title), Bars.WEAR to stringResource(R.string.wear_label),
                Bars.EFFICIENCY to stringResource(R.string.efficiency), Bars.SCREEN to stringResource(R.string.screen_time),
            ),
            bars,
        ) { bars = it }
        Gap(8.dp)
        BarChart(
            data.map {
                when (bars) {
                    Bars.CHARGED -> it.chargedPct
                    Bars.USED -> it.usedPct
                    Bars.WEAR -> it.wear
                    Bars.EFFICIENCY -> (it.efficiency ?: 0.0) * 100
                    Bars.SCREEN -> it.screenOnMs / 3_600_000.0
                }
            },
            data.map { label(it.start) },
            when (bars) { Bars.CHARGED, Bars.EFFICIENCY -> t.charge; Bars.USED, Bars.WEAR -> t.drain; Bars.SCREEN -> t.sleep },
            { if (bars == Bars.WEAR) f.num(it, 1) else if (bars == Bars.SCREEN) f.num(it, if (it < 5 && it % 1.0 != 0.0) 1 else 0) else f.pct(it) },
            stringResource(R.string.history_chart_title), sel, { picked = it },
        )
        Gap(12.dp)
        val b = data[sel]
        Text(if (period == Period.WEEK) stringResource(R.string.week_of, label(b.start)) else label(b.start), style = MaterialTheme.typography.titleSmall)
        Gap(8.dp)
        Stats {
            Stat(stringResource(R.string.charged_title), f.pct(b.chargedPct), style = Figures.small)
            Stat(stringResource(R.string.used_title), f.pct(b.usedPct), style = Figures.small)
            Stat(stringResource(R.string.wear_label), f.cycles(b.wear), style = Figures.small)
            Stat(stringResource(R.string.efficiency), f.pct(b.efficiency?.times(100)), style = Figures.small)
            Stat(stringResource(R.string.screen_time), f.duration(b.screenOnMs), style = Figures.small)
        }
    }
}

@Composable
fun SessionScreen(vm: MainViewModel, s: Settings, id: Long, back: () -> Unit) {
    val f = LocalFmt.current
    val session by remember(id) { vm.app.dao.session(id) }.collectAsStateWithLifecycle(null)
    val samples by remember(id) { vm.app.dao.samplesOf(id) }.collectAsStateWithLifecycle(emptyList())
    var deleting by rememberSaveable { mutableStateOf(false) }
    val x = session
    Screen(
        stringResource(if (x?.charging == false) R.string.session_use else R.string.session_charge), back,
        actions = { if (x != null && !x.open) IconButton({ deleting = true }) { Icon(Icons.Rounded.Delete, stringResource(R.string.delete)) } },
    ) { pad ->
        if (deleting) AlertDialog(
            { deleting = false }, title = { Text(stringResource(R.string.delete_title)) }, text = { Text(stringResource(R.string.delete_text)) },
            confirmButton = { TextButton({ deleting = false; vm.delete(id); back() }) { Text(stringResource(R.string.delete)) } },
            dismissButton = { TextButton({ deleting = false }) { Text(stringResource(R.string.cancel)) } },
        )
        CardGrid(pad) {
            if (x == null) return@CardGrid
            card("overview") {
                Panel(f.dateTime(x.startTime), note = stringResource(R.string.range_levels, f.pct(x.startLevel), f.pct(x.endLevel), f.duration(x.endTime - x.startTime))) {
                    Stats {
                        Stat(stringResource(R.string.total), f.mah(x.totalMah.takeIf { x.measured }))
                        Stat(stringResource(R.string.energy), stringResource(R.string.unit_wh, f.num(x.energyMwh / 1000, 1)))
                        Stat(stringResource(R.string.max_temp), f.temp(x.maxTempC))
                        if (x.charging) Stat(stringResource(R.string.peak_power), f.watts((x.peakMw / 1000).takeIf { x.measured }))
                    }
                }
            }
            if (samples.size >= 2) card("chart") { SessionChart(samples, x) }
            if (x.charging) {
                card("wear") { WearCard(x, s) }
                card("capacity") {
                    Panel(stringResource(R.string.capacity_title)) {
                        Stats { Stat(stringResource(R.string.estimated), f.mah(Health.capacityOf(x).takeIf { x.levelDelta >= 5 })) }
                        Gap(8.dp)
                        Muted(validityText(Health.validity(x, s.rules)))
                        if (!x.open) SwitchRow(stringResource(R.string.exclude), x.excluded, { vm.setExcluded(id, it) }, stringResource(R.string.exclude_note))
                    }
                }
                card("charger") { ChargerCard(vm, x) }
            } else {
                card("totals") { UsageTotals(x) }
                card("speed") { UsageSpeed(x) }
                card("sleep") { SleepCard(x) }
                card("apps") { AppsCard(vm, s, x) }
            }
        }
    }
}

@Composable
private fun SessionChart(samples: List<Sample>, x: Session) {
    val f = LocalFmt.current
    val t = LocalTones.current
    var metric by rememberSaveable { mutableStateOf(Metric.LEVEL) }
    var at by remember { mutableStateOf<Double?>(null) }
    Panel(stringResource(R.string.session_chart)) {
        Chips(
            listOf(
                Metric.LEVEL to stringResource(R.string.level), Metric.CURRENT to stringResource(R.string.current), Metric.POWER to stringResource(R.string.power),
                Metric.TEMPERATURE to stringResource(R.string.temperature), Metric.VOLTAGE to stringResource(R.string.voltage),
            ),
            metric,
        ) { metric = it }
        fun value(p: Sample): Double? = when (metric) {
            Metric.LEVEL -> p.level.toDouble()
            Metric.CURRENT -> p.currentMa
            Metric.POWER -> p.powerW
            Metric.TEMPERATURE -> f.tempValue(p.tempC.toDouble())
            else -> p.voltageMv / 1000.0
        }
        val color = when (metric) { Metric.TEMPERATURE -> t.heat; Metric.VOLTAGE -> t.sleep; else -> if (x.charging) t.charge else t.drain }
        val p = at?.let { a -> samples.minBy { kotlin.math.abs(it.time - a) } } ?: samples.last()
        LineChart(
            listOf(Line(samples.map { it.time.toDouble() to value(it) }, color, fill = metric != Metric.TEMPERATURE && metric != Metric.VOLTAGE)),
            samples.first().time.toDouble(), samples.last().time.toDouble().coerceAtLeast(samples.first().time + 60_000.0),
            { if (metric == Metric.LEVEL) f.pct(it) else f.num(it, if (metric == Metric.CURRENT) 0 else if (metric == Metric.VOLTAGE) 2 else 1) }, { f.time(it.toLong()) },
            stringResource(R.string.session_chart), includeZero = metric == Metric.CURRENT || metric == Metric.POWER,
            bounds = if (metric == Metric.LEVEL) 0.0..100.0 else null, selectedX = at, spoken = f.time(p.time) + ", " + f.pct(p.level) + ", " + f.ma(p.currentMa), onPick = { at = it },
        )
        Gap(10.dp)
        Muted(f.dateTime(p.time))
        Gap(6.dp)
        Stats {
            Stat(stringResource(R.string.level), f.pct(p.level), style = Figures.small)
            Stat(stringResource(R.string.current), f.ma(p.currentMa), style = Figures.small)
            Stat(stringResource(R.string.power), f.watts(p.powerW), style = Figures.small)
            Stat(stringResource(R.string.temperature), f.temp(p.tempC), style = Figures.small)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChargerCard(vm: MainViewModel, x: Session) {
    val known by remember { vm.app.dao.chargers() }.collectAsStateWithLifecycle(emptyList())
    var name by rememberSaveable(x.id, x.charger) { mutableStateOf(x.charger.orEmpty()) }
    Panel(stringResource(R.string.charger_used), note = stringResource(R.string.charger_used_note)) {
        OutlinedTextField(name, { name = it.take(40) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.charger_name)) })
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            known.filter { it != x.charger }.take(6).forEach { SuggestionChip({ vm.setCharger(x.id, it) }, { Text(it) }) }
        }
        TextAction(stringResource(R.string.save), enabled = name.trim() != x.charger.orEmpty()) { vm.setCharger(x.id, name) }
    }
}

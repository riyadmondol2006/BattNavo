package com.riyadm.BattNavo.ui.screens

import android.content.Context
import android.content.Intent
import android.provider.Settings as SystemSettings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import androidx.core.os.LocaleListCompat
import com.riyadm.BattNavo.BuildConfig
import com.riyadm.BattNavo.R
import com.riyadm.BattNavo.data.IconStyle
import com.riyadm.BattNavo.data.MeasureMode
import com.riyadm.BattNavo.data.Settings
import com.riyadm.BattNavo.data.TempUnit
import com.riyadm.BattNavo.data.ThemeMode
import com.riyadm.BattNavo.monitor.Notifications
import com.riyadm.BattNavo.monitor.exportChime
import com.riyadm.BattNavo.monitor.shareDiagnostics
import com.riyadm.BattNavo.ui.LocalFmt
import com.riyadm.BattNavo.ui.MainViewModel
import com.riyadm.BattNavo.ui.components.CardGrid
import com.riyadm.BattNavo.ui.components.Gap
import com.riyadm.BattNavo.ui.components.LinkRow
import com.riyadm.BattNavo.ui.components.Muted
import com.riyadm.BattNavo.ui.components.Panel
import com.riyadm.BattNavo.ui.components.RadioLine
import com.riyadm.BattNavo.ui.components.Screen
import com.riyadm.BattNavo.ui.components.StepSlider
import com.riyadm.BattNavo.ui.components.SwitchRow
import com.riyadm.BattNavo.ui.components.card
import java.util.Locale
import kotlin.math.roundToInt

/** Languages with a translation in res/values-*. */
val AppLanguages = listOf(
    "en", "ar", "bg", "bn", "ca", "cs", "da", "de", "el", "es", "fa", "fi", "fr", "hi", "hr", "hu", "id", "it", "ja", "ko", "ms", "nb", "nl", "pl",
    "pt-BR", "pt-PT", "ro", "ru", "sk", "sl", "sq", "sr-Latn", "sv", "ta", "th", "tr", "uk", "vi", "zh-CN", "zh-TW",
)

@Composable
fun <T> ChoiceRow(title: String, options: List<Pair<T, String>>, selected: T, note: String? = null, onSelect: (T) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    LinkRow(title, note, options.firstOrNull { it.first == selected }?.second) { open = true }
    if (open) AlertDialog(
        { open = false }, title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                options.forEach { (v, label) -> RadioLine(label, v == selected) { onSelect(v); open = false } }
            }
        },
        confirmButton = { TextButton({ open = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
fun SliderRow(title: String, value: Int, range: IntRange, label: (Int) -> String, step: Int = 1, enabled: Boolean = true, onDone: (Int) -> Unit) {
    var pos by remember(value) { mutableFloatStateOf(value.toFloat()) }
    val shown = (pos / step).roundToInt() * step
    val a = if (enabled) 1f else 0.45f
    Column {
        Row(Modifier.fillMaxWidth()) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface.copy(alpha = a))
            Text(label(shown), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary.copy(alpha = a))
        }
        StepSlider(pos, { pos = it }, range.first.toFloat()..range.last.toFloat(), ((range.last - range.first) / step - 1).coerceAtLeast(0), title, label(shown), Modifier, enabled) { onDone((it / step).roundToInt() * step) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeRow(title: String, minutes: Int, enabled: Boolean, onSet: (Int) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val f = LocalFmt.current
    if (enabled) LinkRow(title, value = f.clock(minutes)) { open = true }
    if (open) {
        val state = rememberTimePickerState(minutes / 60, minutes % 60, android.text.format.DateFormat.is24HourFormat(LocalContext.current))
        AlertDialog(
            { open = false }, title = { Text(title) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { TimePicker(state) } },
            confirmButton = { TextButton({ onSet(state.hour * 60 + state.minute); open = false }) { Text(stringResource(R.string.ok)) } },
            dismissButton = { TextButton({ open = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

private fun Context.openChannel(id: String) {
    val i = Intent(SystemSettings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(SystemSettings.EXTRA_APP_PACKAGE, packageName).putExtra(SystemSettings.EXTRA_CHANNEL_ID, id)
    if (!launchSafely(i)) launchSafely(Intent(SystemSettings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(SystemSettings.EXTRA_APP_PACKAGE, packageName))
}

@Composable
fun SettingsScreen(vm: MainViewModel, s: Settings, go: (String) -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    val f = LocalFmt.current
    var capacity by rememberSaveable { mutableStateOf(false) }
    if (capacity) CapacityDialog(vm, s) { capacity = false }
    val unused = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { }
    Screen(stringResource(R.string.settings), back) { pad ->
        CardGrid(pad) {
            card("alerts") {
                Panel(stringResource(R.string.set_alerts)) {
                    SwitchRow(stringResource(R.string.alarm_title), s.alarmOn, { v -> vm.edit { it.copy(alarmOn = v) } }, stringResource(R.string.set_alarm_note, f.pct(s.target)))
                    if (s.alarmOn) {
                        SliderRow(stringResource(R.string.set_target), s.target, 50..100, { f.pct(it) }) { v -> vm.edit { it.copy(target = v) } }
                        ChoiceRow(
                            stringResource(R.string.set_repeat),
                            listOf(0 to stringResource(R.string.repeat_never)) + listOf(2, 5, 10, 15).map { it to f.duration(it * 60_000L) }, s.repeatMin,
                        ) { v -> vm.edit { it.copy(repeatMin = v) } }
                        SwitchRow(stringResource(R.string.set_loud), s.loudAlarm, { v -> vm.edit { it.copy(loudAlarm = v) } }, stringResource(R.string.set_loud_note))
                        if (s.loudAlarm) ChoiceRow(
                            stringResource(R.string.set_ring), listOf(0 to stringResource(R.string.ring_forever)) + listOf(30, 60, 120, 300).map { it to stringResource(R.string.unit_s, f.num(it.toDouble())) }, s.ringSeconds,
                        ) { v -> vm.edit { it.copy(ringSeconds = v) } }
                    }
                    SwitchRow(stringResource(R.string.set_full), s.fullOn, { v -> vm.edit { it.copy(fullOn = v) } }, stringResource(R.string.set_full_note))
                    SwitchRow(stringResource(R.string.set_hot), s.hotOn, { v -> vm.edit { it.copy(hotOn = v) } })
                    if (s.hotOn) SliderRow(stringResource(R.string.set_hot_limit), s.hotC, 35..55, { f.temp(it.toDouble(), 0) }) { v -> vm.edit { it.copy(hotC = v) } }
                    SwitchRow(stringResource(R.string.set_cold), s.coldOn, { v -> vm.edit { it.copy(coldOn = v) } }, stringResource(R.string.set_cold_note))
                    if (s.coldOn) SliderRow(stringResource(R.string.set_cold_limit), s.coldC, -10..15, { f.temp(it.toDouble(), 0) }) { v -> vm.edit { it.copy(coldC = v) } }
                    SwitchRow(stringResource(R.string.set_low), s.lowOn, { v -> vm.edit { it.copy(lowOn = v) } })
                    if (s.lowOn) SliderRow(stringResource(R.string.set_low_limit), s.low, 5..50, { f.pct(it) }, 5) { v -> vm.edit { it.copy(low = v) } }
                    SwitchRow(stringResource(R.string.set_drain), s.drainOn, { v -> vm.edit { it.copy(drainOn = v) } }, stringResource(R.string.set_drain_note))
                    SwitchRow(stringResource(R.string.set_speak), s.speakAlerts, { v -> vm.edit { it.copy(speakAlerts = v) } }, stringResource(R.string.set_speak_note))
                    SwitchRow(stringResource(R.string.set_quiet), s.quietOn, { v -> vm.edit { it.copy(quietOn = v) } }, stringResource(R.string.set_quiet_note))
                    TimeRow(stringResource(R.string.quiet_from), s.quietStart, s.quietOn) { v -> vm.edit { it.copy(quietStart = v) } }
                    TimeRow(stringResource(R.string.quiet_to), s.quietEnd, s.quietOn) { v -> vm.edit { it.copy(quietEnd = v) } }
                    LinkRow(stringResource(R.string.set_sound), stringResource(R.string.set_sound_note)) { context.openChannel(if (s.loudAlarm) Notifications.CH_CHARGE_LOUD else Notifications.CH_CHARGE) }
                    if (android.os.Build.VERSION.SDK_INT >= 29) {
                        val saved = stringResource(R.string.chime_saved)
                        val failed = stringResource(R.string.failed)
                        LinkRow(stringResource(R.string.set_chime), stringResource(R.string.set_chime_note)) {
                            Toast.makeText(context, if (exportChime(context)) saved else failed, Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
            card("status") {
                Panel(stringResource(R.string.set_status)) {
                    ChoiceRow(
                        stringResource(R.string.set_icon),
                        listOf(
                            IconStyle.RING to stringResource(R.string.icon_ring), IconStyle.PERCENT to stringResource(R.string.icon_percent), IconStyle.CURRENT to stringResource(R.string.current),
                            IconStyle.POWER to stringResource(R.string.power), IconStyle.TEMPERATURE to stringResource(R.string.temperature),
                            IconStyle.TIME_LEFT to stringResource(R.string.metric_time), IconStyle.POWER_TEMPERATURE to stringResource(R.string.icon_two, stringResource(R.string.power), stringResource(R.string.temperature)),
                            IconStyle.PERCENT_POWER to stringResource(R.string.icon_two, stringResource(R.string.icon_percent), stringResource(R.string.power)),
                        ),
                        s.iconStyle,
                    ) { v -> vm.edit { it.copy(iconStyle = v) } }
                    SwitchRow(stringResource(R.string.set_details), s.notificationDetails, { v -> vm.edit { it.copy(notificationDetails = v) } })
                    if (android.os.Build.VERSION.SDK_INT >= 36) {
                        SwitchRow(stringResource(R.string.set_live), s.liveUpdate, { v -> vm.edit { it.copy(liveUpdate = v) } }, stringResource(R.string.set_live_note))
                    }
                    SwitchRow(stringResource(R.string.set_icon_charging), s.iconOnlyCharging, { v -> vm.edit { it.copy(iconOnlyCharging = v) } }, enabled = !s.quietStatus)
                    SwitchRow(stringResource(R.string.set_min), s.quietStatus, { v -> vm.edit { it.copy(quietStatus = v) } }, stringResource(R.string.set_min_note))
                    SwitchRow(stringResource(R.string.set_lock), s.showOnLockscreen, { v -> vm.edit { it.copy(showOnLockscreen = v) } })
                    LinkRow(stringResource(R.string.set_channels), stringResource(R.string.set_channels_note)) { context.openChannel(if (s.quietStatus) Notifications.CH_STATUS_MIN else Notifications.CH_STATUS) }
                    LinkRow(stringResource(R.string.overlay_title), stringResource(R.string.overlay_note)) { go("overlay") }
                    LinkRow(stringResource(R.string.dream_title), stringResource(R.string.dream_note)) { context.launchSafely(Intent(SystemSettings.ACTION_DREAM_SETTINGS)) }
                }
            }
            card("look") {
                Panel(stringResource(R.string.set_look)) {
                    ChoiceRow(
                        stringResource(R.string.set_theme),
                        listOf(
                            ThemeMode.SYSTEM to stringResource(R.string.theme_system), ThemeMode.LIGHT to stringResource(R.string.theme_light),
                            ThemeMode.DARK to stringResource(R.string.theme_dark), ThemeMode.AMOLED to stringResource(R.string.theme_amoled),
                        ),
                        s.theme,
                    ) { v -> vm.edit { it.copy(theme = v) } }
                    if (android.os.Build.VERSION.SDK_INT >= 31) SwitchRow(stringResource(R.string.set_dynamic), s.dynamicColor, { v -> vm.edit { it.copy(dynamicColor = v) } })
                    ChoiceRow(
                        stringResource(R.string.set_temp),
                        listOf(TempUnit.AUTO to stringResource(R.string.automatic), TempUnit.CELSIUS to "°C", TempUnit.FAHRENHEIT to "°F"), s.tempUnit,
                    ) { v -> vm.edit { it.copy(tempUnit = v) } }
                    val current = AppCompatDelegate.getApplicationLocales().toLanguageTags()
                    ChoiceRow(
                        stringResource(R.string.set_language),
                        listOf("" to stringResource(R.string.theme_system)) + AppLanguages.map { tag ->
                            val l = Locale.forLanguageTag(tag)
                            tag to l.getDisplayName(l).replaceFirstChar { it.titlecase(l) }
                        },
                        AppLanguages.firstOrNull { Locale.forLanguageTag(it).toLanguageTag() == current } ?: "",
                    ) { AppCompatDelegate.setApplicationLocales(if (it.isEmpty()) LocaleListCompat.getEmptyLocaleList() else LocaleListCompat.forLanguageTags(it)) }
                }
            }
            card("battery") {
                Panel(stringResource(R.string.set_battery)) {
                    LinkRow(stringResource(R.string.design), value = if (s.designMah > 0) f.mah(s.designMah.toDouble()) else stringResource(R.string.not_set)) { capacity = true }
                    LinkRow(stringResource(R.string.calibrate_title), stringResource(R.string.calibrate_note)) { go("calibrate") }
                    SwitchRow(stringResource(R.string.dual_title), s.dualCell, { v -> vm.editMeasurement { it.copy(dualCell = v) } }, stringResource(R.string.dual_note))
                    SwitchRow(stringResource(R.string.series_title), s.seriesCells, { v -> vm.edit { it.copy(seriesCells = v) } }, stringResource(R.string.series_note), enabled = s.dualCell)
                    ChoiceRow(
                        stringResource(R.string.set_measure),
                        listOf(MeasureMode.AUTO to stringResource(R.string.automatic), MeasureMode.COUNTER to stringResource(R.string.measure_counter), MeasureMode.CURRENT to stringResource(R.string.measure_current)),
                        s.measure,
                        when (s.counterTrusted) { true -> stringResource(R.string.counter_good); false -> stringResource(R.string.counter_bad); null -> stringResource(R.string.counter_unknown) },
                    ) { v -> vm.edit { it.copy(measure = v) } }
                    SwitchRow(stringResource(R.string.set_wake), s.wakeWhileCharging, { v -> vm.edit { it.copy(wakeWhileCharging = v) } }, stringResource(R.string.set_wake_note))
                    SwitchRow(stringResource(R.string.set_ignore_high), s.ignoreHigh, { v -> vm.editMeasurement { it.copy(ignoreHigh = v) } }, stringResource(R.string.set_ignore_high_note))
                    SwitchRow(stringResource(R.string.set_ignore_low), s.ignoreLow, { v -> vm.editMeasurement { it.copy(ignoreLow = v) } }, stringResource(R.string.set_ignore_low_note))
                    SliderRow(stringResource(R.string.set_min_delta), s.minDelta, 30..80, { f.pct(it) }, 5) { v -> vm.editMeasurement { it.copy(minDelta = v) } }
                }
            }
            card("data") {
                Panel(stringResource(R.string.set_data)) {
                    LinkRow(stringResource(R.string.backup_title), stringResource(R.string.backup_note)) { go("backup") }
                    SwitchRow(stringResource(R.string.set_apps), s.trackApps, { v -> vm.edit { it.copy(trackApps = v) } }, stringResource(R.string.set_apps_note))
                    ChoiceRow(
                        stringResource(R.string.set_keep), listOf(30, 90, 180, 365).map { it to f.duration(it * 86_400_000L).substringBefore(' ') }, s.keepSamplesDays, stringResource(R.string.set_keep_note),
                    ) { v -> vm.edit { it.copy(keepSamplesDays = v) } }
                    SwitchRow(stringResource(R.string.set_broadcast), s.broadcasts, { v -> vm.edit { it.copy(broadcasts = v) } }, stringResource(R.string.set_broadcast_note))
                }
            }
            card("reliable") {
                Panel(stringResource(R.string.set_reliable)) {
                    LinkRow(stringResource(R.string.notice_power_title), stringResource(R.string.set_power_note)) { context.requestUnrestricted() }
                    LinkRow(stringResource(R.string.set_unused), stringResource(R.string.set_unused_note)) {
                        // Phones without any store that manages this throw instead of answering.
                        val intent = runCatching { IntentCompat.createManageUnusedAppRestrictionsIntent(context, context.packageName) }
                            .getOrDefault(Intent(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()))
                        runCatching { unused.launch(intent) }
                    }
                    LinkRow(stringResource(R.string.set_oem), stringResource(R.string.set_oem_note)) {
                        context.openUrl("https://dontkillmyapp.com/" + android.os.Build.MANUFACTURER.lowercase().filter { it.isLetterOrDigit() })
                    }
                    SwitchRow(stringResource(R.string.set_gaps), s.detectGaps, { v -> vm.edit { it.copy(detectGaps = v) } })
                }
            }
            card("about") {
                Panel(stringResource(R.string.set_about)) {
                    LinkRow(stringResource(R.string.update_title), stringResource(R.string.version, BuildConfig.VERSION_NAME)) { go("update") }
                    SwitchRow(stringResource(R.string.set_auto_update), s.checkUpdates, { v -> vm.edit { it.copy(checkUpdates = v) } }, stringResource(R.string.set_auto_update_note))
                    LinkRow(stringResource(R.string.changelog_title)) { go("changelog") }
                    LinkRow(stringResource(R.string.set_tips)) { vm.edit { it.copy(hiddenTips = emptySet()) } }
                    SwitchRow(stringResource(R.string.set_verbose), s.verboseLog, { v -> vm.edit { it.copy(verboseLog = v) } })
                    LinkRow(stringResource(R.string.set_diagnostics), stringResource(R.string.set_diagnostics_note)) { shareDiagnostics(vm.app, context, s) }
                    LinkRow(stringResource(R.string.set_feedback), stringResource(R.string.set_feedback_note)) { context.openUrl("https://github.com/${BuildConfig.UPDATE_REPO}/issues") }
                    LinkRow(stringResource(R.string.set_source)) { context.openUrl("https://github.com/${BuildConfig.UPDATE_REPO}") }
                    Gap(8.dp)
                    Muted(stringResource(R.string.privacy_note))
                }
            }
        }
    }
}


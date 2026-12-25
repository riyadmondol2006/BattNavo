package com.riyadm.BattNavo.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.riyadm.BattNavo.R
import com.riyadm.BattNavo.data.Settings
import com.riyadm.BattNavo.monitor.AppUsageTracker
import com.riyadm.BattNavo.monitor.Monitor
import com.riyadm.BattNavo.monitor.MonitorService
import com.riyadm.BattNavo.ui.LocalFmt
import com.riyadm.BattNavo.ui.MainViewModel
import com.riyadm.BattNavo.ui.components.Gap
import com.riyadm.BattNavo.ui.components.Muted
import com.riyadm.BattNavo.ui.components.Panel
import com.riyadm.BattNavo.ui.components.TextAction
import com.riyadm.BattNavo.ui.theme.Figures
import com.riyadm.BattNavo.ui.theme.LocalTones
import kotlinx.coroutines.launch

private const val PAGES = 4

@Composable
fun OnboardingScreen(vm: MainViewModel, s: Settings, onDone: (() -> Unit)?) {
    val pager = rememberPagerState { PAGES }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    fun finish() = scope.launch {
        vm.app.settings.updateData { it.copy(onboarded = true, monitorOn = true) }
        MonitorService.start(context)
        onDone?.invoke()
    }
    BackHandler(pager.currentPage > 0) { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } }
    Column(Modifier.fillMaxSize().safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        HorizontalPager(pager, Modifier.weight(1f), beyondViewportPageCount = 0) { page ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(Modifier.widthIn(max = 520.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp)) {
                    when (page) {
                        0 -> Welcome()
                        1 -> Protect(vm, s)
                        2 -> Measure(vm, s, pager.settledPage == 2)
                        else -> Permissions(vm)
                    }
                }
            }
        }
        Row(Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                repeat(PAGES) { i ->
                    Box(Modifier.size(width = if (i == pager.currentPage) 22.dp else 8.dp, height = 8.dp).clip(CircleShape).background(if (i == pager.currentPage) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant))
                }
            }
            if (pager.currentPage < PAGES - 1) Button({ scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } }) { Text(stringResource(R.string.next)) }
            else Button({ finish() }) { Text(stringResource(R.string.start)) }
        }
    }
}

@Composable
private fun Title(text: String) = Text(text, style = MaterialTheme.typography.headlineMedium)

@Composable
private fun Welcome() {
    Box(Modifier.size(104.dp).clip(RoundedCornerShape(26.dp))) {
        Image(painterResource(R.drawable.ic_launcher_background), null, Modifier.fillMaxSize())
        Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.fillMaxSize())
    }
    Gap(24.dp)
    Title(stringResource(R.string.intro_title))
    Gap(10.dp)
    Text(stringResource(R.string.intro_text), style = MaterialTheme.typography.bodyLarge)
    Gap(18.dp)
    listOf(R.string.intro_point_1, R.string.intro_point_2, R.string.intro_point_3).forEach {
        Row(Modifier.padding(vertical = 6.dp)) {
            Icon(Icons.Rounded.CheckCircle, null, Modifier.size(22.dp), tint = LocalTones.current.charge)
            Text(stringResource(it), Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun Protect(vm: MainViewModel, s: Settings) {
    Title(stringResource(R.string.intro_protect_title))
    Gap(10.dp)
    Text(stringResource(R.string.intro_protect_text), style = MaterialTheme.typography.bodyLarge)
    Gap(18.dp)
    AlarmCard(vm, s, null)
}

@Composable
private fun Measure(vm: MainViewModel, s: Settings, visible: Boolean) {
    val f = LocalFmt.current
    var capacity by rememberSaveable { mutableStateOf(false) }
    if (capacity) CapacityDialog(vm, s) { capacity = false }
    LaunchedEffect(Unit) {
        if (s.designMah == 0) vm.app.reader.designCapacity()?.let { c -> vm.edit { it.copy(designMah = c) } }
    }
    Title(stringResource(R.string.intro_measure_title))
    Gap(10.dp)
    Text(stringResource(R.string.calibrate_text), style = MaterialTheme.typography.bodyLarge)
    Gap(18.dp)
    Panel(stringResource(R.string.calibrate_sensor)) { if (visible) Calibrator(vm, s) }
    Gap(12.dp)
    Panel(stringResource(R.string.design)) {
        Text(if (s.designMah > 0) f.mah(s.designMah.toDouble()) else stringResource(R.string.not_set), style = Figures.medium)
        Gap(4.dp)
        Muted(stringResource(R.string.design_help))
        TextAction(stringResource(R.string.set_design)) { capacity = true }
    }
    Gap(10.dp)
    Muted(stringResource(R.string.intro_measure_skip))
}

@Composable
private fun Permissions(vm: MainViewModel) {
    val context = LocalContext.current
    val notify = onResume { vm.app.notifications.allowed() }
    val power = onResume { Monitor.isUnrestricted(context) }
    val usage = onResume { AppUsageTracker.hasAccess(context) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) context.launchSafely(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName))
    }
    Title(stringResource(R.string.intro_permissions_title))
    Gap(10.dp)
    Text(stringResource(R.string.intro_permissions_text), style = MaterialTheme.typography.bodyLarge)
    Gap(18.dp)
    Permission(R.string.perm_notify, R.string.perm_notify_text, notify) {
        if (Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        else context.launchSafely(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName))
    }
    Permission(R.string.perm_power, R.string.perm_power_text, power) { context.requestUnrestricted() }
    Permission(R.string.perm_usage, R.string.perm_usage_text, usage) { context.openUsageAccess() }
}

@Composable
private fun Permission(title: Int, text: Int, granted: Boolean, request: () -> Unit) {
    Panel(modifier = Modifier.padding(bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
                Muted(stringResource(text))
            }
            if (granted) Icon(Icons.Rounded.CheckCircle, stringResource(R.string.granted), tint = LocalTones.current.charge)
            else OutlinedButton(request) { Text(stringResource(R.string.allow)) }
        }
    }
}

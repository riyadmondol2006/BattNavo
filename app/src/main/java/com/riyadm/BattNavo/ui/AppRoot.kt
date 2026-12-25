package com.riyadm.BattNavo.ui

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.riyadm.BattNavo.Fmt
import com.riyadm.BattNavo.R
import com.riyadm.BattNavo.data.Settings
import com.riyadm.BattNavo.ui.screens.BackgroundScreen
import com.riyadm.BattNavo.ui.screens.BackupScreen
import com.riyadm.BattNavo.ui.screens.BatteryFactsScreen
import com.riyadm.BattNavo.ui.screens.CalibrateScreen
import com.riyadm.BattNavo.ui.screens.ChangelogScreen
import com.riyadm.BattNavo.ui.screens.ChargeScreen
import com.riyadm.BattNavo.ui.screens.ChargersScreen
import com.riyadm.BattNavo.ui.screens.GadgetsScreen
import com.riyadm.BattNavo.ui.screens.HealthScreen
import com.riyadm.BattNavo.ui.screens.HistoryScreen
import com.riyadm.BattNavo.ui.screens.HomeScreen
import com.riyadm.BattNavo.ui.screens.OnboardingScreen
import com.riyadm.BattNavo.ui.screens.OverlayScreen
import com.riyadm.BattNavo.ui.screens.PlugScreen
import com.riyadm.BattNavo.ui.screens.SessionScreen
import com.riyadm.BattNavo.ui.screens.SettingsScreen
import com.riyadm.BattNavo.ui.screens.UpdateScreen
import com.riyadm.BattNavo.ui.screens.UsageScreen
import kotlinx.coroutines.flow.MutableStateFlow

val LocalFmt = staticCompositionLocalOf<Fmt> { error("No formatter") }

private data class Tab(val route: String, val label: Int, val icon: ImageVector)

private val tabs = listOf(
    Tab("home", R.string.tab_home, Icons.Rounded.Explore),
    Tab("charge", R.string.tab_charge, Icons.Rounded.Bolt),
    Tab("usage", R.string.tab_usage, Icons.Rounded.PhoneAndroid),
    Tab("health", R.string.tab_health, Icons.Rounded.FavoriteBorder),
    Tab("history", R.string.tab_history, Icons.Rounded.History),
)

private val openScreens = setOf("settings", "overlay", "chargers", "battery", "update", "changelog", "backup", "calibrate", "plug", "gadgets", "background")

fun NavController.tab(route: String) = navigate(route) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

@Composable
fun AppRoot(vm: MainViewModel, s: Settings, pending: MutableStateFlow<String?>) {
    val context = LocalContext.current
    val config = LocalConfiguration.current
    val fmt = remember(s.tempUnit, config) { Fmt(context, s.tempUnit) }
    CompositionLocalProvider(LocalFmt provides fmt) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            if (!s.onboarded) OnboardingScreen(vm, s, null) else Main(vm, s, pending)
        }
    }
}

@Composable
private fun Main(vm: MainViewModel, s: Settings, pending: MutableStateFlow<String?>) {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val target by pending.collectAsStateWithLifecycle()
    LaunchedEffect(target) {
        val r = target ?: return@LaunchedEffect
        // Leave detail screens first, or the tab would remember them and reopen there later.
        if (tabs.none { it.route == nav.currentDestination?.route }) nav.popBackStack("home", false)
        // Any app can start this activity, so accept only screens that exist and take no argument.
        if (tabs.any { it.route == r }) nav.tab(r) else if (r in openScreens) nav.navigate(r) { launchSingleTop = true }
        pending.value = null
    }
    val window = LocalWindowInfo.current.containerDpSize
    // Short windows (landscape phones, split screen) cannot spare the height for a bottom bar.
    val rail = window.width >= 600.dp || window.height < 420.dp
    val onTab = tabs.any { it.route == route }
    // One call site for the graph: rotating must not reset the screens inside it.
    Row(Modifier.fillMaxSize()) {
        if (rail && onTab) NavigationRail(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Start + WindowInsetsSides.Vertical),
        ) {
            Column(Modifier.fillMaxHeight().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                tabs.forEach { t -> NavigationRailItem(t.route == route, { nav.tab(t.route) }, { Icon(t.icon, null) }, label = { TabLabel(t.label) }) }
            }
        }
        Column(Modifier.weight(1f)) {
            val inset = when {
                !onTab -> Modifier
                rail -> Modifier.consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Start))
                else -> Modifier.consumeWindowInsets(WindowInsets.navigationBars)
            }
            Box(Modifier.weight(1f).then(inset)) { Graph(nav, vm, s) }
            if (!rail && onTab) NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                tabs.forEach { t -> NavigationBarItem(t.route == route, { nav.tab(t.route) }, { Icon(t.icon, null) }, label = { TabLabel(t.label) }) }
            }
        }
    }
}

/** Five labels share the width of the screen, so they grow less than other text. */
@Composable
private fun TabLabel(id: Int) {
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    Text(stringResource(id), fontSize = (12f * scale.coerceAtMost(1.15f) / scale).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Graph(nav: androidx.navigation.NavHostController, vm: MainViewModel, s: Settings) {
    val back: () -> Unit = { nav.popBackStack() }
    val go: (String) -> Unit = { r -> if (tabs.any { it.route == r }) nav.tab(r) else nav.navigate(r) { launchSingleTop = true } }
    NavHost(nav, "home", enterTransition = { fadeIn(tween(160)) }, exitTransition = { fadeOut(tween(90)) }) {
        composable("home") { HomeScreen(vm, s, go) }
        composable("charge") { ChargeScreen(vm, s, go) }
        composable("usage") { UsageScreen(vm, s, go) }
        composable("health") { HealthScreen(vm, s, go) }
        composable("history") { HistoryScreen(vm, s, go) }
        composable("session/{id}", listOf(navArgument("id") { type = NavType.LongType })) { SessionScreen(vm, s, it.arguments!!.getLong("id"), back) }
        composable("settings") { SettingsScreen(vm, s, go, back) }
        composable("overlay") { OverlayScreen(vm, s, back) }
        composable("plug") { PlugScreen(vm, s, go, back) }
        composable("gadgets") { GadgetsScreen(vm, back) }
        composable("background") { BackgroundScreen(back) }
        composable("chargers") { ChargersScreen(vm, back) }
        composable("battery") { BatteryFactsScreen(vm, s, go, back) }
        composable("update") { UpdateScreen(vm, s, back) }
        composable("changelog") { ChangelogScreen(back) }
        composable("backup") { BackupScreen(vm, s, back) }
        composable("guide") { OnboardingScreen(vm, s, back) }
        composable("calibrate") { CalibrateScreen(vm, s, back) }
    }
}

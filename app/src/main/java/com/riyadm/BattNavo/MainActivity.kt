package com.riyadm.BattNavo

import android.content.Intent
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.riyadm.BattNavo.monitor.MonitorService
import com.riyadm.BattNavo.ui.AppRoot
import com.riyadm.BattNavo.ui.MainViewModel
import com.riyadm.BattNavo.ui.theme.BattNavoTheme
import com.riyadm.BattNavo.ui.theme.LocalDark
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {
    private val vm: MainViewModel by viewModels()
    private val route = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        splash.setKeepOnScreenCondition { vm.settings.value == null }
        if (savedInstanceState == null) route.value = intent.getStringExtra(EXTRA_ROUTE)
        enableEdgeToEdge()
        setContent {
            val settings by vm.settings.collectAsStateWithLifecycle()
            val s = settings ?: return@setContent
            BattNavoTheme(s.theme, s.dynamicColor) {
                val dark = LocalDark.current
                DisposableEffect(dark) {
                    val clear = android.graphics.Color.TRANSPARENT
                    val style = if (dark) SystemBarStyle.dark(clear) else SystemBarStyle.light(clear, clear)
                    enableEdgeToEdge(style, style)
                    onDispose { }
                }
                AppRoot(vm, s, route)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        route.value = intent.getStringExtra(EXTRA_ROUTE)
    }

    override fun onStart() {
        super.onStart()
        val app = application as App
        app.monitor.watching = true
        lifecycleScope.launch {
            val s = app.settings.data.first()
            if (s.onboarded && s.monitorOn) MonitorService.start(this@MainActivity)
        }
    }

    override fun onStop() {
        (application as App).monitor.watching = false
        super.onStop()
    }

    companion object {
        const val EXTRA_ROUTE = "route"
    }
}

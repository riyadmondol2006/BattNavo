package com.riyadm.BattNavo.dream

import android.service.dreams.DreamService
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.riyadm.BattNavo.App
import com.riyadm.BattNavo.Fmt
import com.riyadm.BattNavo.R
import com.riyadm.BattNavo.core.Predictor
import com.riyadm.BattNavo.data.Settings
import com.riyadm.BattNavo.data.ThemeMode
import com.riyadm.BattNavo.ui.components.Dial
import com.riyadm.BattNavo.ui.theme.BattNavoTheme
import com.riyadm.BattNavo.ui.theme.Figures
import com.riyadm.BattNavo.ui.theme.LocalTones
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.random.Random

/** Android screen saver: clock, dial and charging power on a black screen. */
class BatteryDream : DreamService(), LifecycleOwner, SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry get() = saved.savedStateRegistry

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        isScreenBright = false
        if (registry.currentState == Lifecycle.State.INITIALIZED) saved.performRestore(null)
        val view = ComposeView(this).apply {
            setViewTreeLifecycleOwner(this@BatteryDream)
            setViewTreeSavedStateRegistryOwner(this@BatteryDream)
            setContent { Saver(application as App) }
        }
        setContentView(view)
        registry.currentState = Lifecycle.State.RESUMED
    }

    override fun onDetachedFromWindow() {
        registry.currentState = Lifecycle.State.DESTROYED
        super.onDetachedFromWindow()
    }
}

@Composable
private fun Saver(app: App) {
    val s by app.settings.data.collectAsStateWithLifecycle(Settings())
    val live by app.monitor.live.collectAsStateWithLifecycle()
    var clock by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var shift by remember { mutableStateOf(IntOffset.Zero) }
    LaunchedEffect(Unit) {
        while (true) {
            clock = System.currentTimeMillis()
            // Moves a little every half minute so nothing burns into an OLED screen.
            shift = IntOffset(Random.nextInt(-36, 37), Random.nextInt(-70, 71))
            delay(30_000)
        }
    }
    BattNavoTheme(ThemeMode.AMOLED, false) {
        val c = ContextCompat.getContextForLanguage(app)
        val f = remember(s.tempUnit) { Fmt(c, s.tempUnit) }
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            Column(Modifier.offset { shift }, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(f.time(clock), style = Figures.large, color = Color(0xFFB8C6C3))
                Spacer(Modifier.height(20.dp))
                val l = live ?: return@Column
                val color = if (l.now.charging) LocalTones.current.charge else Color(0xFF7FD6CD)
                Dial(l.now.level, s.target.takeIf { s.alarmOn }, color, LocalTones.current.drain, false, f.pct(l.now.level), Modifier.padding(horizontal = 40.dp)) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(f.pct(l.now.level), style = Figures.hero, color = Color(0xFFDEE6E4))
                        l.now.powerW?.let { Text(f.watts(abs(it)), style = Figures.medium, color = color) }
                    }
                }
                Spacer(Modifier.height(20.dp))
                val left = when {
                    l.full -> c.getString(R.string.dial_full)
                    l.held -> c.getString(R.string.held_note)
                    l.now.charging -> Predictor.charge(l.session, l.now.level, 100, l.smoothMa, true, l.capacityMah).mixedMs?.let { c.getString(R.string.time_to, f.duration(it), f.pct(100)) }
                    else -> null
                }
                Text(listOfNotNull(left, f.temp(l.now.tempC)).joinToString("  ·  "), color = Color(0xFF8FA09D))
            }
        }
    }
}

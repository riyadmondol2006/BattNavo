package com.riyadm.BattNavo.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.riyadm.BattNavo.App
import com.riyadm.BattNavo.Fmt
import com.riyadm.BattNavo.R
import com.riyadm.BattNavo.data.Metric
import com.riyadm.BattNavo.data.WidgetBackground
import com.riyadm.BattNavo.data.WidgetStyle
import com.riyadm.BattNavo.ui.LocalFmt
import com.riyadm.BattNavo.ui.MainViewModel
import com.riyadm.BattNavo.ui.components.CardGrid
import com.riyadm.BattNavo.ui.components.Panel
import com.riyadm.BattNavo.ui.components.RadioLine
import com.riyadm.BattNavo.ui.components.Screen
import com.riyadm.BattNavo.ui.components.card
import com.riyadm.BattNavo.ui.theme.BattNavoTheme
import kotlinx.coroutines.launch

/** Style of one widget. Launchers open it when a widget is added or edited. */
class WidgetConfigActivity : AppCompatActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        setResult(Activity.RESULT_CANCELED, result)
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return finish()
        enableEdgeToEdge()
        val plain = AppWidgetManager.getInstance(this).getAppWidgetInfo(id)?.provider?.className == LevelWidgetReceiver::class.java.name
        setContent {
            val settings by vm.settings.collectAsStateWithLifecycle()
            val s = settings ?: return@setContent
            BattNavoTheme(s.theme, s.dynamicColor) {
                CompositionLocalProvider(LocalFmt provides Fmt(this, s.tempUnit)) {
                    Editor(s.widgets[id] ?: WidgetStyle(), !plain) { style ->
                        lifecycleScope.launch {
                            (application as App).settings.updateData { it.copy(widgets = it.widgets + (id to style)) }
                            Widgets.refresh(this@WidgetConfigActivity)
                            setResult(Activity.RESULT_OK, result)
                            finish()
                        }
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun Editor(start: WidgetStyle, values: Boolean, save: (WidgetStyle) -> Unit) {
        var background by rememberSaveable { mutableStateOf(start.background) }
        var metrics by rememberSaveable { mutableStateOf<List<Metric>>(ArrayList(start.metrics)) }
        Screen(stringResource(R.string.widget_style), ::finish) { pad ->
            CardGrid(pad) {
                card("background") {
                    Panel(stringResource(R.string.overlay_opacity)) {
                        listOf(WidgetBackground.SOLID to R.string.widget_solid, WidgetBackground.GLASS to R.string.widget_glass, WidgetBackground.NONE to R.string.widget_none)
                            .forEach { (v, label) -> RadioLine(stringResource(label), background == v) { background = v } }
                    }
                }
                if (values) card("values") {
                    Panel(stringResource(R.string.overlay_values), note = stringResource(R.string.widget_values_note)) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(
                                Metric.POWER to R.string.power, Metric.CURRENT to R.string.current, Metric.TEMPERATURE to R.string.temperature,
                                Metric.VOLTAGE to R.string.voltage, Metric.TIME_LEFT to R.string.metric_time,
                            ).forEach { (m, label) ->
                                FilterChip(m in metrics, { metrics = ArrayList(if (m in metrics) metrics - m else (metrics + m).takeLast(3)) }, { Text(stringResource(label)) })
                            }
                        }
                    }
                }
                card("save") { Button({ save(WidgetStyle(background, metrics)) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.save)) } }
            }
        }
    }
}

package com.riyadm.BattNavo.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.material3.ColorProviders
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider as GlanceColor
import com.riyadm.BattNavo.App
import com.riyadm.BattNavo.Fmt
import com.riyadm.BattNavo.MainActivity
import com.riyadm.BattNavo.R
import com.riyadm.BattNavo.core.Predictor
import com.riyadm.BattNavo.core.Sample
import com.riyadm.BattNavo.core.Snapshot
import com.riyadm.BattNavo.data.Metric
import com.riyadm.BattNavo.data.Settings
import com.riyadm.BattNavo.data.WidgetBackground
import com.riyadm.BattNavo.data.WidgetStyle
import com.riyadm.BattNavo.monitor.Live
import com.riyadm.BattNavo.ui.theme.DarkColors
import com.riyadm.BattNavo.ui.theme.LightColors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs

private val Colors = ColorProviders(light = LightColors, dark = DarkColors)
private val Small = DpSize(56.dp, 48.dp)
private val Medium = DpSize(140.dp, 100.dp)
private val Wide = DpSize(240.dp, 100.dp)
private val Tall = DpSize(240.dp, 160.dp)

/** Text and accent colours for one background. Without a card the text sits on the wallpaper, so it is always white. */
internal class Ink(val text: GlanceColor, val soft: GlanceColor, val bar: GlanceColor, val track: GlanceColor)

internal class Reading(val c: Context, val now: Snapshot, val live: Live?, val s: Settings, val f: Fmt, val style: WidgetStyle) {
    val state: String
        get() = c.getString(if (live?.full == true) R.string.state_full else if (live?.held == true) R.string.state_held else if (now.charging) R.string.state_charging else R.string.state_discharging)

    val left: String?
        get() = live?.let {
            when {
                it.full || it.held -> null
                now.charging -> {
                    val goal = if (s.alarmOn && now.level < s.target) s.target else 100
                    Predictor.charge(it.session, now.level, goal, it.smoothMa, now.screenOn, it.capacityMah).mixedMs?.let { ms -> c.getString(R.string.time_to, f.duration(ms), f.pct(goal)) }
                }
                else -> c.getString(R.string.time_left, f.duration(it.profile.remainingMs(now.level, it.profile.mixedPctH)))
            }
        }

    fun value(m: Metric): String = when (m) {
        Metric.CURRENT -> f.ma(now.currentMa)
        Metric.POWER -> f.watts(now.powerW?.let { abs(it) })
        Metric.TEMPERATURE -> f.temp(now.tempC)
        Metric.VOLTAGE -> f.volts(now.voltageMv)
        Metric.LEVEL -> f.pct(now.level)
        else -> left ?: state
    }
}

abstract class BaseWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext as App
        val first = app.settings.data.first()
        load(app)
        val widgetId = runCatching { GlanceAppWidgetManager(context).getAppWidgetId(id) }.getOrDefault(0)
        provideContent {
            // One composition lives for a while and serves several updates, so read fresh values inside it.
            val turn by Widgets.turn.collectAsState()
            val s by app.settings.data.collectAsState(first)
            val live = remember(turn, s) { app.monitor.live.value }
            val now = remember(turn, s) { live?.now ?: app.reader.read(s) }
            val c = ContextCompat.getContextForLanguage(context)
            GlanceTheme(Colors) { Frame(Reading(c, now, live, s, Fmt(c, s.tempUnit), s.widgets[widgetId] ?: WidgetStyle()), turn) }
        }
    }

    /** Fetches what the first frame needs, so the widget never shows an empty one. */
    protected open suspend fun load(app: App) {}

    @Composable
    private fun Frame(r: Reading, turn: Int) {
        val solid = r.style.background == WidgetBackground.SOLID
        fun fixed(c: Color) = ColorProvider(day = c, night = c)
        val accent = if (r.now.charging) GlanceTheme.colors.primary else GlanceTheme.colors.tertiary
        val ink = if (solid) Ink(GlanceTheme.colors.onSurface, GlanceTheme.colors.onSurfaceVariant, accent, GlanceTheme.colors.surfaceVariant)
        else Ink(fixed(Color.White), fixed(Color(0xE6FFFFFF)), fixed(if (r.now.charging) Color(0xFF72D79C) else Color(0xFFFFB597)), fixed(Color(0x55FFFFFF)))
        var m = GlanceModifier.fillMaxSize().appWidgetBackground().cornerRadius(24.dp)
        m = when (r.style.background) {
            WidgetBackground.SOLID -> m.background(GlanceTheme.colors.widgetBackground)
            WidgetBackground.GLASS -> m.background(fixed(Color(0x80101818)))
            WidgetBackground.NONE -> m
        }
        val pad = if (LocalSize.current.width < Medium.width) 8.dp else 16.dp
        Box(m.padding(pad).clickable(actionStartActivity(Intent(r.c, MainActivity::class.java))), contentAlignment = Alignment.Center) { Content(r, ink, turn) }
    }

    @Composable
    internal abstract fun Content(r: Reading, ink: Ink, turn: Int)

    internal fun text(color: GlanceColor, size: Int, bold: Boolean = false) =
        TextStyle(color = color, fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)
}

/** Level, chosen values and time left. */
class BatteryWidget : BaseWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(Small, Medium, Wide))

    @Composable
    override fun Content(r: Reading, ink: Ink, turn: Int) {
        val size = LocalSize.current
        val picked = r.style.metrics
        if (size.width < Medium.width || size.height < Medium.height) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(r.f.pct(r.now.level), style = text(ink.text, 22, true))
                picked.firstOrNull()?.let { Text(r.value(it), style = text(ink.soft, 12), maxLines = 1) }
            }
            return
        }
        Column(GlanceModifier.fillMaxWidth()) {
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(GlanceModifier.defaultWeight()) {
                    Text(r.f.pct(r.now.level), style = text(ink.text, 32, true))
                    Text(r.state, style = text(ink.soft, 13), maxLines = 1)
                }
                if (size.width >= Wide.width) Column(horizontalAlignment = Alignment.End) {
                    picked.firstOrNull()?.let { Text(r.value(it), style = text(ink.text, 18, true), maxLines = 1) }
                    if (picked.size > 1) Text(picked.drop(1).joinToString(" · ") { r.value(it) }, style = text(ink.soft, 13), maxLines = 1)
                }
            }
            Spacer(GlanceModifier.height(10.dp))
            LinearProgressIndicator(r.now.level / 100f, GlanceModifier.fillMaxWidth().height(6.dp), ink.bar, ink.track)
            Spacer(GlanceModifier.height(8.dp))
            Text(r.left ?: r.f.temp(r.now.tempC), style = text(ink.soft, 13), maxLines = 1)
        }
    }
}

/** Nothing but a percentage, as large as the space allows. */
class LevelWidget : BaseWidget() {
    override val sizeMode = SizeMode.Exact

    @Composable
    override fun Content(r: Reading, ink: Ink, turn: Int) {
        val size = LocalSize.current
        // Three digits and a percent sign are about 2.3 times as wide as the font size.
        val font = minOf(size.height.value * 0.55f, (size.width.value - 24) / 2.35f).coerceIn(16f, 140f)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(r.f.pct(r.now.level), style = text(ink.text, font.toInt(), true), maxLines = 1)
            if (size.height > 90.dp) Text(r.left ?: r.state, style = text(ink.soft, 13), maxLines = 1)
        }
    }
}

/** The last 24 hours at a glance. */
class GraphWidget : BaseWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(Medium, Wide, Tall))
    private var samples: List<Sample> = emptyList()

    override suspend fun load(app: App) {
        samples = app.dao.samplesSince(System.currentTimeMillis() - DAY)
    }

    @Composable
    override fun Content(r: Reading, ink: Ink, turn: Int) {
        val app = LocalContext.current.applicationContext as App
        val size = LocalSize.current
        val density = app.resources.displayMetrics.density
        val first = remember(size) { graph(samples, System.currentTimeMillis(), size, density) }
        val image by produceState(first, turn, size) {
            val now = System.currentTimeMillis()
            value = graph(app.dao.samplesSince(now - DAY), now, size, density)
        }
        Column(GlanceModifier.fillMaxSize()) {
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(r.f.pct(r.now.level), style = text(ink.text, 20, true), modifier = GlanceModifier.defaultWeight())
                Text(r.value(r.style.metrics.firstOrNull() ?: Metric.POWER), style = text(ink.soft, 13), maxLines = 1)
            }
            image?.let { Image(ImageProvider(it), null, GlanceModifier.fillMaxWidth().defaultWeight().padding(top = 6.dp), ContentScale.FillBounds, ColorFilter.tint(ink.bar)) }
        }
    }

    private companion object {
        const val DAY = 24 * 3_600_000L

        /** One white shape with varying opacity; the widget tints it to match its background. */
        fun graph(samples: List<Sample>, now: Long, size: DpSize, density: Float): Bitmap? {
            if (samples.size < 2) return null
            val scale = density.coerceAtMost(2f)
            val w = ((size.width.value - 32) * scale).toInt().coerceIn(80, 900)
            val h = ((size.height.value - 60) * scale).toInt().coerceIn(40, 500)
            val bmp = createBitmap(w, h)
            val cv = Canvas(bmp)
            val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.White.toArgb(); style = Paint.Style.STROKE; strokeWidth = 2.5f * scale; strokeJoin = Paint.Join.ROUND }
            val fill = Paint().apply { color = Color.White.toArgb(); alpha = 60 }
            fun x(t: Long) = ((t - (now - DAY)).toFloat() / DAY * w)
            fun y(level: Int) = h - 2 * scale - level / 100f * (h - 4 * scale)
            val line = Path()
            samples.forEachIndexed { i, s -> if (i == 0) line.moveTo(x(s.time), y(s.level)) else line.lineTo(x(s.time), y(s.level)) }
            val area = Path(line).apply { lineTo(x(samples.last().time), h.toFloat()); lineTo(x(samples.first().time), h.toFloat()); close() }
            cv.drawPath(area, fill)
            cv.drawPath(line, stroke)
            return bmp
        }
    }
}

abstract class BaseReceiver : GlanceAppWidgetReceiver() {
    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        val app = context.applicationContext as App
        app.scope.launch { app.settings.updateData { it.copy(widgets = it.widgets - appWidgetIds.toSet()) } }
    }
}

class BatteryWidgetReceiver : BaseReceiver() {
    override val glanceAppWidget: GlanceAppWidget = BatteryWidget()
}

class LevelWidgetReceiver : BaseReceiver() {
    override val glanceAppWidget: GlanceAppWidget = LevelWidget()
}

class GraphWidgetReceiver : BaseReceiver() {
    override val glanceAppWidget: GlanceAppWidget = GraphWidget()
}

fun canPinWidget(context: Context) = AppWidgetManager.getInstance(context).isRequestPinAppWidgetSupported

fun pinWidget(context: Context, receiver: Class<out GlanceAppWidgetReceiver>) {
    AppWidgetManager.getInstance(context).requestPinAppWidget(ComponentName(context, receiver), null, null)
}

object Widgets {
    val turn = MutableStateFlow(0)

    suspend fun refresh(context: Context) {
        turn.value++
        listOf(BatteryWidget(), LevelWidget(), GraphWidget()).forEach { w -> runCatching { w.updateAll(context) } }
    }
}

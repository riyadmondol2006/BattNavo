package com.riyadm.BattNavo.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.riyadm.BattNavo.R
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/** Compass bezel with one tick per percent. The orange marker shows where the charge alarm is set. */
@Composable
fun Dial(level: Int, target: Int?, color: Color, markerColor: Color, charging: Boolean, description: String, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val shown by animateFloatAsState(level.toFloat(), tween(700), label = "level")
    val off = MaterialTheme.colorScheme.outlineVariant
    // The sweep only runs while charging, and system-wide "remove animations" stops it.
    val sweep = if (charging) {
        rememberInfiniteTransition(label = "sweep").animateFloat(0f, 1f, infiniteRepeatable(tween(2600, easing = LinearEasing)), label = "sweep")
    } else null
    Box(modifier.widthIn(max = 320.dp).aspectRatio(1f).semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2
            val outer = r - 14.dp.toPx()
            val head = sweep?.value?.times(shown)
            for (i in 0 until 100) {
                val major = i % 10 == 0
                val lit = i < shown
                var c = if (lit) color else off
                if (lit && head != null) {
                    val d = head - i
                    c = color.copy(alpha = if (d in 0f..14f) 1f else 0.62f)
                }
                val len = (if (major) 20.dp else 13.dp).toPx()
                rotate(i * 3.6f) {
                    drawLine(c, Offset(center.x, center.y - outer), Offset(center.x, center.y - outer + len), (if (major) 3.4f else 2.4f).dp.toPx(), StrokeCap.Round)
                }
            }
            if (target != null) rotate(target * 3.6f) {
                val top = center.y - r
                val w = 6.dp.toPx()
                drawPath(Path().apply { moveTo(center.x - w, top); lineTo(center.x + w, top); lineTo(center.x, top + 10.dp.toPx()); close() }, markerColor)
            }
        }
        content()
    }
}

/** Round axis steps: 1, 2 or 5 times a power of ten. */
internal fun niceStep(range: Double, count: Int): Double {
    if (range <= 0) return 1.0
    val raw = range / count
    val mag = 10.0.pow(floor(log10(raw)))
    val f = raw / mag
    return mag * when {
        f <= 1 -> 1.0
        f <= 2 -> 2.0
        f <= 5 -> 5.0
        else -> 10.0
    }
}

data class Line(val points: List<Pair<Double, Double?>>, val color: Color, val fill: Boolean = false, val dashed: Boolean = false, val dots: Boolean = false, val width: Float = 2f)

/**
 * Line chart with a zero-aware scale. x runs from [minX] to [maxX]; null values break the line.
 * [onPick] receives an x value while the user drags or taps, or null when the finger lifts.
 */
@Composable
fun LineChart(
    lines: List<Line>,
    minX: Double,
    maxX: Double,
    yLabel: (Double) -> String,
    xLabel: (Double) -> String,
    description: String,
    modifier: Modifier = Modifier,
    includeZero: Boolean = false,
    bounds: ClosedFloatingPointRange<Double>? = null,
    selectedX: Double? = null,
    spoken: String? = null,
    onPick: ((Double) -> Unit)? = null,
) {
    val measurer = rememberTextMeasurer()
    val scale = LocalDensity.current.fontScale
    val axis = AXIS * scale.coerceIn(1f, 1.7f)
    val stops = lines.firstOrNull { l -> l.points.any { it.second != null } }?.points.orEmpty().filter { it.second != null }.map { it.first }
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    val grid = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    val style = TextStyle(fontSize = 11.sp, color = soft)
    val pick by rememberUpdatedState(onPick)
    val range by rememberUpdatedState(minX to maxX)
    Canvas(
        modifier.fillMaxWidth().height(170.dp * scale.coerceIn(1f, 1.4f)).semantics { contentDescription = description }
            .stepper(spoken, onPick != null && stops.size > 1) { step ->
                val at = stops.indices.minByOrNull { abs(stops[it] - (selectedX ?: stops.last())) } ?: 0
                pick?.invoke(stops[(at + step).coerceIn(stops.indices)])
            }
            .pointerInput(onPick != null, axis) {
                if (onPick == null) return@pointerInput
                fun at(x: Float) {
                    val left = axis.dp.toPx()
                    val f = ((x - left) / (size.width - left)).coerceIn(0f, 1f)
                    pick?.invoke(range.first + (range.second - range.first) * f)
                }
                detectHorizontalDragGestures(onDragStart = { at(it.x) }) { c, _ -> at(c.position.x) }
            }
            .pointerInput(onPick != null, axis) {
                if (onPick == null) return@pointerInput
                detectTapGestures { o ->
                    val left = axis.dp.toPx()
                    val f = ((o.x - left) / (size.width - left)).coerceIn(0f, 1f)
                    pick?.invoke(range.first + (range.second - range.first) * f)
                }
            },
    ) {
        val ys = lines.flatMap { l -> l.points.mapNotNull { it.second } }
        if (ys.isEmpty()) return@Canvas
        var lo = bounds?.start ?: ys.min()
        var hi = bounds?.endInclusive ?: ys.max()
        if (includeZero) { lo = minOf(lo, 0.0); hi = maxOf(hi, 0.0) }
        if (hi - lo < 1e-6) { hi += maxOf(1.0, abs(hi) * 0.05); lo -= if (includeZero && lo == 0.0) 0.0 else maxOf(1.0, abs(lo) * 0.05) }
        val step = niceStep(hi - lo, 4)
        if (bounds == null) { lo = floor(lo / step) * step; hi = kotlin.math.ceil(hi / step) * step }
        val left = axis.dp.toPx()
        val bottom = size.height - 20.dp.toPx() * scale
        val top = 6.dp.toPx()
        val spanX = (maxX - minX).takeIf { it > 0 } ?: 1.0
        fun px(x: Double) = (left + (x - minX) / spanX * (size.width - left)).toFloat()
        fun py(y: Double) = (bottom - (y - lo) / (hi - lo) * (bottom - top)).toFloat()

        var v = kotlin.math.ceil(lo / step) * step
        while (v <= hi + step * 0.01) {
            val y = py(v)
            drawLine(if (abs(v) < step * 0.01 && lo < 0) soft.copy(alpha = 0.7f) else grid, Offset(left, y), Offset(size.width, y), 1.dp.toPx())
            label(measurer, yLabel(v), style, 0f, y, left - 6.dp.toPx())
            v += step
        }
        val ends = measurer.measure(xLabel(minX), style, maxLines = 1).size.width + measurer.measure(xLabel(maxX), style, maxLines = 1).size.width
        for (i in 0..2) {
            val x = minX + spanX * i / 2
            val m = measurer.measure(xLabel(x), style, maxLines = 1)
            if (i == 1 && ends + m.size.width + 24.dp.toPx() > size.width - left) continue
            val at = when (i) { 0 -> left; 1 -> px(x) - m.size.width / 2; else -> size.width - m.size.width }
            drawText(m, topLeft = Offset(at, size.height - m.size.height))
        }
        val base = py(if (lo <= 0 && hi >= 0) 0.0 else lo)
        lines.forEach { l ->
            val path = Path()
            var open = false
            var startX = 0f
            var lastX = 0f
            fun fillSegment() {
                if (!l.fill || !open) return
                val f = Path().apply { addPath(path); lineTo(lastX, base); lineTo(startX, base); close() }
                drawPath(f, Brush.verticalGradient(listOf(l.color.copy(alpha = 0.28f), l.color.copy(alpha = 0.04f)), top, bottom))
            }
            fun stroke() {
                if (open) drawPath(
                    path, l.color,
                    style = Stroke(l.width.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = if (l.dashed) PathEffect.dashPathEffect(floatArrayOf(14f, 12f)) else null),
                )
            }
            l.points.forEach { (x, y) ->
                if (y == null) {
                    fillSegment(); stroke(); path.reset(); open = false
                } else {
                    val a = px(x)
                    val b = py(y.coerceIn(lo, hi))
                    if (!open) { path.moveTo(a, b); startX = a; open = true } else path.lineTo(a, b)
                    lastX = a
                }
            }
            if (l.width > 0) { fillSegment(); stroke() }
            if (l.dots) l.points.forEach { (x, y) -> if (y != null) drawCircle(l.color, 3.5.dp.toPx(), Offset(px(x), py(y.coerceIn(lo, hi)))) }
        }
        if (selectedX != null && selectedX in minX..maxX) {
            val x = px(selectedX)
            drawLine(soft, Offset(x, top), Offset(x, bottom), 1.5.dp.toPx())
        }
    }
}

private const val AXIS = 46f

private fun DrawScope.label(m: TextMeasurer, text: String, style: TextStyle, x: Float, midY: Float, maxW: Float) {
    val t = m.measure(text, style, maxLines = 1)
    drawText(t, topLeft = Offset((x + maxW - t.size.width).coerceAtLeast(0f), (midY - t.size.height / 2).coerceIn(0f, size.height - t.size.height)))
}

/** Lets a screen reader hear the selected value and move to the one before or after it. */
@Composable
private fun Modifier.stepper(spoken: String?, enabled: Boolean, move: (Int) -> Unit): Modifier {
    val previous = stringResource(R.string.back)
    val next = stringResource(R.string.next)
    return semantics {
        if (spoken != null) stateDescription = spoken
        if (enabled) customActions = listOf(CustomAccessibilityAction(next) { move(1); true }, CustomAccessibilityAction(previous) { move(-1); true })
    }
}

@Composable
fun BarChart(values: List<Double>, labels: List<String>, color: Color, yLabel: (Double) -> String, description: String, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val scale = LocalDensity.current.fontScale
    val axis = AXIS * scale.coerceIn(1f, 1.7f)
    val spoken = if (selected in values.indices) labels[selected] + ", " + yLabel(values[selected]) else null
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    val grid = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    val style = TextStyle(fontSize = 11.sp, color = soft)
    val count by rememberUpdatedState(values.size)
    val select by rememberUpdatedState(onSelect)
    Canvas(
        modifier.fillMaxWidth().height(190.dp * scale.coerceIn(1f, 1.4f)).semantics { contentDescription = description }
            .stepper(spoken, values.size > 1) { step -> select((selected + step).coerceIn(0, count - 1)) }
            .pointerInput(axis) {
            detectTapGestures { o ->
                val left = axis.dp.toPx()
                if (count > 0) select(((o.x - left) / (size.width - left) * count).toInt().coerceIn(0, count - 1))
            }
        },
    ) {
        if (values.isEmpty()) return@Canvas
        val left = axis.dp.toPx()
        val bottom = size.height - 20.dp.toPx() * scale
        val top = 6.dp.toPx()
        val max = values.max().takeIf { it > 0 } ?: 1.0
        val step = niceStep(max, 4)
        val hi = kotlin.math.ceil(max / step) * step
        var v = 0.0
        while (v <= hi + step * 0.01) {
            val y = (bottom - v / hi * (bottom - top)).toFloat()
            drawLine(grid, Offset(left, y), Offset(size.width, y), 1.dp.toPx())
            label(measurer, yLabel(v), style, 0f, y, left - 6.dp.toPx())
            v += step
        }
        val slot = (size.width - left) / values.size
        val w = (slot * 0.62f).coerceAtMost(26.dp.toPx())
        val widest = labels.maxOf { measurer.measure(it, style, maxLines = 1).size.width } + 8.dp.toPx()
        val every = kotlin.math.ceil(widest / slot).toInt().coerceAtLeast(1)
        values.forEachIndexed { i, x ->
            val h = (x / hi * (bottom - top)).toFloat()
            val cx = left + slot * (i + 0.5f)
            if (h > 0.5f) drawRoundRect(color.copy(alpha = if (i == selected) 1f else 0.45f), Offset(cx - w / 2, bottom - h), Size(w, h), CornerRadius(minOf(w / 3, h / 2)))
            if ((values.size - 1 - i) % every == 0) {
                val t = measurer.measure(labels[i], style, maxLines = 1)
                drawText(t, topLeft = Offset((cx - t.size.width / 2).coerceIn(left, size.width - t.size.width), size.height - t.size.height))
            }
        }
    }
}

/** One horizontal bar split into coloured shares. */
@Composable
fun SplitBar(parts: List<Pair<Double, Color>>, description: String, modifier: Modifier = Modifier) {
    val empty = MaterialTheme.colorScheme.surfaceContainerHighest
    Canvas(modifier.fillMaxWidth().height(12.dp).clip(CircleShape).background(empty).semantics { contentDescription = description }) {
        val sum = parts.sumOf { it.first }.takeIf { it > 0 } ?: return@Canvas
        var x = 0f
        parts.forEach { (v, c) ->
            val w = (v / sum * size.width).toFloat()
            if (w > 0) drawRect(c, Offset(x, 0f), Size((w - 2.dp.toPx()).coerceAtLeast(1f), size.height))
            x += w
        }
    }
}

@Composable
fun Meter(fraction: Float, color: Color, modifier: Modifier = Modifier) {
    val empty = MaterialTheme.colorScheme.surfaceContainerHighest
    Canvas(modifier.fillMaxWidth().height(6.dp)) {
        val r = CornerRadius(size.height / 2)
        drawRoundRect(empty, cornerRadius = r)
        val w = size.width * fraction.coerceIn(0f, 1f)
        if (w > 0) drawRoundRect(color, size = Size(maxOf(w, size.height), size.height), cornerRadius = r)
    }
}

@Composable
fun Legend(items: List<Pair<String, Color>>, modifier: Modifier = Modifier) {
    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    androidx.compose.foundation.layout.FlowRow(modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        items.forEach { (t, c) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(c))
                Box(Modifier.width(6.dp))
                Text(t, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

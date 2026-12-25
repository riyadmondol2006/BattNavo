package com.riyadm.BattNavo.ui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.riyadm.BattNavo.R
import com.riyadm.BattNavo.ui.theme.Figures
import com.riyadm.BattNavo.ui.theme.LocalTones

/** Cards flow into as many columns as fit, so one layout serves phones, landscape and tablets. */
@Composable
fun CardGrid(padding: PaddingValues, modifier: Modifier = Modifier, content: LazyStaggeredGridScope.() -> Unit) {
    val dir = LocalLayoutDirection.current
    LazyVerticalStaggeredGrid(
        columns = StaggeredGridCells.Adaptive(330.dp),
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = padding.calculateStartPadding(dir) + 14.dp, end = padding.calculateEndPadding(dir) + 14.dp,
            top = padding.calculateTopPadding() + 6.dp, bottom = padding.calculateBottomPadding() + 20.dp,
        ),
        verticalItemSpacing = 12.dp,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

fun LazyStaggeredGridScope.card(key: String, wide: Boolean = false, content: @Composable () -> Unit) =
    item(key = key, span = if (wide) StaggeredGridItemSpan.FullLine else null) { content() }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Screen(title: String, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}, content: @Composable (PaddingValues) -> Unit) {
    val behavior = TopAppBarDefaults.pinnedScrollBehavior(rememberTopAppBarState())
    Scaffold(
        modifier = Modifier.nestedScroll(behavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    if (onBack != null) IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back))
                    }
                },
                actions = actions,
                scrollBehavior = behavior,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background, scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )
        },
        content = content,
    )
}

@Composable
fun Panel(title: String? = null, modifier: Modifier = Modifier, note: String? = null, action: (@Composable () -> Unit)? = null, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val body: @Composable () -> Unit = {
        Column(Modifier.padding(18.dp).animateContentSize()) {
            if (title != null) {
                Row(Modifier.fillMaxWidth().heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() })
                    action?.invoke()
                }
                if (note != null) Muted(note)
                Gap(12.dp)
            }
            content()
        }
    }
    val shape = MaterialTheme.shapes.large
    val color = MaterialTheme.colorScheme.surfaceContainerLow
    if (onClick != null) Surface(onClick = onClick, modifier = modifier.fillMaxWidth(), shape = shape, color = color) { body() }
    else Surface(modifier = modifier.fillMaxWidth(), shape = shape, color = color) { body() }
}

@Composable fun Gap(h: Dp) = Spacer(Modifier.size(h))

@Composable
fun Muted(text: String, modifier: Modifier = Modifier, align: TextAlign? = null) =
    Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = align)

/** A labelled figure. */
@Composable
fun Stat(label: String, value: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurface, style: TextStyle = Figures.medium, dot: Color? = null) {
    Column(modifier.semantics(mergeDescendants = true) {}) {
        Text(value, style = style, color = color, maxLines = 1, softWrap = false)
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (dot != null) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
                Spacer(Modifier.width(6.dp))
            }
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Figures that wrap onto new lines instead of shrinking. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Stats(modifier: Modifier = Modifier, content: @Composable () -> Unit) =
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(28.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) { content() }

data class TableRow(val label: String, val cells: List<String>, val dot: Color? = null, val strong: Boolean = false, val indent: Boolean = false)

@Composable
fun DataTable(rows: List<TableRow>, header: List<String>? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (header != null) TableLine(TableRow("", header), head = true)
        rows.forEach { TableLine(it, head = false) }
    }
}

@Composable
private fun TableLine(r: TableRow, head: Boolean) {
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    if (LocalDensity.current.fontScale >= 1.25f && r.cells.size > 1) {
        // Large text needs the full width for the label, so the values move to their own line.
        Column(Modifier.fillMaxWidth().padding(start = if (r.indent) 14.dp else 0.dp, bottom = 10.dp).semantics(mergeDescendants = true) {}) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (r.dot != null) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(r.dot))
                    Spacer(Modifier.width(8.dp))
                }
                Text(r.label, style = MaterialTheme.typography.bodyMedium, color = if (r.strong) MaterialTheme.colorScheme.onSurface else soft)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { r.cells.forEach { Text(it, style = Figures.row) } }
        }
        return
    }
    Row(Modifier.fillMaxWidth().heightIn(min = if (head) 22.dp else 34.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1.25f).padding(start = if (r.indent) 14.dp else 0.dp), verticalAlignment = Alignment.CenterVertically) {
            if (r.dot != null) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(r.dot))
                Spacer(Modifier.width(8.dp))
            }
            Text(r.label, style = MaterialTheme.typography.bodyMedium, color = if (r.strong) MaterialTheme.colorScheme.onSurface else soft)
        }
        r.cells.forEach { c ->
            Text(
                c, Modifier.weight(1f).padding(start = 4.dp), textAlign = TextAlign.End, maxLines = 2,
                style = if (head) MaterialTheme.typography.labelSmall else Figures.row,
                color = if (head) soft else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
fun Tip(text: String, onHide: (() -> Unit)? = null, title: String? = null) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.secondaryContainer) {
        Row(Modifier.padding(start = 16.dp, top = 14.dp, bottom = 14.dp, end = if (onHide != null) 4.dp else 16.dp)) {
            Icon(Icons.Rounded.Lightbulb, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                if (title != null) Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
            }
            if (onHide != null) IconButton(onHide) {
                Icon(Icons.Rounded.Close, stringResource(R.string.hide_tip), tint = MaterialTheme.colorScheme.onSecondaryContainer)
            }
        }
    }
}

@Composable
fun Notice(icon: ImageVector, title: String, text: String, action: String, onAction: () -> Unit, onHide: (() -> Unit)? = null) {
    val t = LocalTones.current
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = t.warnBg, contentColor = t.onWarnBg) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 14.dp, bottom = 6.dp)) {
            Row {
                Icon(icon, null, Modifier.size(22.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(title, style = MaterialTheme.typography.titleSmall)
                    Text(text, style = MaterialTheme.typography.bodyMedium)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (onHide != null) TextButton(onHide) { Text(stringResource(R.string.dismiss), color = t.onWarnBg) }
                TextButton(onAction) { Text(action, color = t.onWarnBg) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> Chips(options: List<Pair<T, String>>, selected: T, modifier: Modifier = Modifier, onSelect: (T) -> Unit) {
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (v, label) -> FilterChip(selected = v == selected, onClick = { onSelect(v) }, label = { Text(label) }) }
    }
}

@Composable
fun SwitchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit, note: String? = null, enabled: Boolean = true) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).toggleable(checked, enabled, Role.Switch, onValueChange = onChange).heightIn(min = 56.dp).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowText(title, note, Modifier.weight(1f), enabled)
        Spacer(Modifier.width(14.dp))
        Switch(checked, null, enabled = enabled)
    }
}

@Composable
fun LinkRow(title: String, note: String? = null, value: String? = null, icon: ImageVector? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onClick).heightIn(min = 56.dp).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(16.dp))
        }
        RowText(title, note, Modifier.weight(1f))
        if (value != null) {
            Spacer(Modifier.width(12.dp))
            Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, textAlign = TextAlign.End, modifier = Modifier.widthIn(max = 150.dp))
        }
    }
}

@Composable
private fun RowText(title: String, note: String?, modifier: Modifier, enabled: Boolean = true) {
    val a = if (enabled) 1f else 0.45f
    Column(modifier) {
        Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface.copy(alpha = a))
        if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = a))
    }
}

@Composable
fun RadioLine(label: String, selected: Boolean, note: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).selectable(selected, role = Role.RadioButton, onClick = onClick).heightIn(min = 48.dp).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, null)
        Spacer(Modifier.width(14.dp))
        RowText(label, note, Modifier.weight(1f))
    }
}

/** Text button whose label lines up with the text above it. */
@Composable
fun TextAction(label: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) =
    TextButton(onClick, modifier.offset(x = (-12).dp), enabled) { Text(label) }

/** Slider that moves in whole steps, with buttons for hitting an exact value. */
@Composable
fun StepSlider(value: Float, onChange: (Float) -> Unit, range: ClosedFloatingPointRange<Float>, steps: Int, label: String, spoken: String, modifier: Modifier = Modifier, enabled: Boolean = true, onDone: (Float) -> Unit) {
    val latest by rememberUpdatedState(value)
    val step = (range.endInclusive - range.start) / (steps + 1)
    fun nudge(by: Float) {
        val next = (latest + by).coerceIn(range)
        onChange(next)
        onDone(next)
    }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton({ nudge(-step) }, enabled = enabled && value > range.start) { Icon(Icons.Rounded.Remove, stringResource(R.string.less_of, label)) }
        Slider(
            value, onChange,
            // Without this, TalkBack reads the position inside the range: 80 % on a 50 to 100 slider becomes "60 percent".
            Modifier.weight(1f).semantics {
                contentDescription = label
                stateDescription = spoken
            },
            enabled, range, steps, { onDone(latest) },
            colors = SliderDefaults.colors(
                activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent, disabledActiveTickColor = Color.Transparent, disabledInactiveTickColor = Color.Transparent,
            ),
        )
        IconButton({ nudge(step) }, enabled = enabled && value < range.endInclusive) { Icon(Icons.Rounded.Add, stringResource(R.string.more_of, label)) }
    }
}

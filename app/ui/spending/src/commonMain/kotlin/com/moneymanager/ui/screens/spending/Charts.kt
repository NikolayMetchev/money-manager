package com.moneymanager.ui.screens.spending

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.spending.Chart
import com.moneymanager.ui.components.AmountText
import com.moneymanager.ui.components.Remark
import com.moneymanager.ui.components.Rule
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words
import kotlin.math.abs
import com.moneymanager.presenter.spending.Column as ChartColumn

private val PLOT = 120.dp

/**
 * Columns, one for each month or year, or the same figures as a table. Choosing one chooses that period. In large type or a
 * narrow window fewer columns are shown rather than smaller ones.
 */
@Composable
internal fun ColumnChart(
    state: SpendingState,
    chart: Chart,
) {
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
        if (state.asTable) {
            ChartTable(state, chart)
        } else {
            Columns(state, chart)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), Arrangement.spacedBy(14.dp)) {
                if (chart.series.size > 1 && !state.asTable) {
                    chart.series.forEachIndexed { index, name -> Legend(name, filled = index == chart.series.lastIndex) }
                }
            }
            TextAction(PageAction(if (state.asTable) "As a chart" else "As a table") { state.asTable = !state.asTable })
        }
    }
}

@Composable
private fun Legend(
    name: String,
    filled: Boolean,
) {
    val color = Theme.colours.accent
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(10.dp).height(10.dp).then(if (filled) Modifier.background(color) else Modifier.border(1.5.dp, color)))
        Words(name, style = Theme.type.small, color = Theme.colours.quiet)
    }
}

@Composable
private fun ChartTable(
    state: SpendingState,
    chart: Chart,
) {
    Column(Modifier.fillMaxWidth()) {
        for (column in chart.columns.asReversed()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button) { state.period = column.period }
                    .semantics { contentDescription = column.words(chart.series) }
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Words(
                    column.name,
                    Modifier.weight(1f),
                    Theme.type.small.copy(fontWeight = if (column.chosen) FontWeight.Bold else FontWeight.Normal),
                )
                chart.series.zip(column.figures).forEach { [what, figure] ->
                    Column(horizontalAlignment = Alignment.End) {
                        AmountText(figure, style = Theme.type.amount.copy(fontSize = 13.sp), color = Theme.colours.ink)
                        if (chart.series.size > 1) Words(what, style = Theme.type.small, color = Theme.colours.quiet)
                    }
                }
            }
            Rule()
        }
    }
}

@Composable
private fun Columns(
    state: SpendingState,
    chart: Chart,
) {
    var looked by remember(chart) { mutableStateOf<ChartColumn?>(null) }
    val each = with(LocalDensity.current) { (if (chart.series.size > 1) 26.sp else 20.sp).toDp() }
    val low =
        chart.columns
            .flatMap { it.bars }
            .minOfOrNull { it }
            ?.coerceAtMost(0f) ?: 0f
    BoxWithConstraints(Modifier.fillMaxWidth().semantics { contentDescription = chart.says }) {
        val count = (maxWidth / each).toInt().coerceIn(1, chart.columns.size)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            for (column in chart.columns.takeLast(count)) {
                OneColumn(chart, column, low, Modifier.weight(1f), onLook = { looked = it }) { state.period = column.period }
            }
        }
    }
    // What a pointer or the keyboard is on, said in words. It keeps its line, so that nothing moves.
    Remark(looked?.words(chart.series) ?: " ")
}

@Composable
private fun OneColumn(
    chart: Chart,
    column: ChartColumn,
    low: Float,
    modifier: Modifier,
    onLook: (ChartColumn?) -> Unit,
    onChoose: () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    val focused by interactions.collectIsFocusedAsState()
    val looked = hovered || focused
    LaunchedEffect(looked) { if (looked) onLook(column) }
    val focus = LocalFocusManager.current
    val words = column.words(chart.series)
    Column(
        modifier
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (event.key) {
                    Key.DirectionLeft -> focus.moveFocus(FocusDirection.Left)
                    Key.DirectionRight -> focus.moveFocus(FocusDirection.Right)
                    else -> false
                }
            }.hoverable(interactions)
            .clickable(interactions, indication = null, role = Role.Button, onClick = onChoose)
            .semantics { contentDescription = words }
            .background(if (focused) Theme.colours.chosen else Theme.colours.ground),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Bars(column, low)
        Words(
            column.label,
            Modifier.fillMaxWidth(),
            Theme.type.small.copy(
                textAlign = TextAlign.Center,
                fontWeight = if (column.chosen) FontWeight.Bold else FontWeight.Normal,
            ),
            if (column.chosen) Theme.colours.ink else Theme.colours.quiet,
            maxLines = 1,
        )
        // The chosen one is told by its name and by a line under it, not by colour alone.
        Box(Modifier.fillMaxWidth().height(2.dp).background(if (column.chosen) Theme.colours.ink else Theme.colours.ground))
    }
}

@Composable
private fun Bars(
    column: ChartColumn,
    low: Float,
) {
    val accent = Theme.colours.accent
    val ink = Theme.colours.ink
    val ground = Theme.colours.ground
    val range = 1f - low
    Box(
        Modifier
            .fillMaxWidth()
            .height(PLOT)
            .drawBehind {
                val zero = size.height * (1f / range)
                val count = column.bars.size
                val gap = 1.dp.toPx()
                val width = (size.width - gap * (count + 1)) / count
                column.bars.forEachIndexed { index, value ->
                    val height = size.height * (abs(value) / range)
                    val top = if (value >= 0) zero - height else zero
                    val left = gap + index * (width + gap)
                    val at = Offset(left, top)
                    val bar = Size(width, height)
                    if (index < column.bars.lastIndex) {
                        // Came in is outlined, and went out is filled.
                        val stroke = 1.5.dp.toPx()
                        drawRect(accent, at, Size(bar.width, stroke))
                        drawRect(accent, at, Size(stroke, bar.height))
                        drawRect(accent, Offset(left + width - stroke, top), Size(stroke, bar.height))
                    } else {
                        drawRect(accent, at, bar)
                        if (column.chosen) hatch(at, bar, ground)
                    }
                }
                drawRect(ink, Offset(0f, zero - 0.5.dp.toPx()), Size(size.width, 1.dp.toPx()))
            },
    )
}

/** Slanted lines through the chosen bar, which tell it without colour. */
private fun DrawScope.hatch(
    at: Offset,
    bar: Size,
    color: Color,
) {
    clipRect(at.x, at.y, at.x + bar.width, at.y + bar.height) {
        var x = at.x - bar.height
        val step = 5.dp.toPx()
        while (x < at.x + bar.width) {
            drawLine(color, Offset(x, at.y + bar.height), Offset(x + bar.height, at.y), 1.5.dp.toPx())
            x += step
        }
    }
}

/** A bar across, with a mark where the period before ended. What is below nothing goes to the left of it. */
@Composable
internal fun Bar(
    lengths: BarLengths,
    height: Dp = 9.dp,
) {
    val accent = Theme.colours.accent
    val ink = Theme.colours.ink
    val range = 1f - lengths.low
    Box(
        Modifier
            .fillMaxWidth()
            .height(height)
            .drawBehind {
                val zero = size.width * (-lengths.low / range)

                fun at(value: Float) = zero + size.width * value / range
                val end = at(lengths.bar)
                drawRect(accent, Offset(minOf(zero, end), 1.dp.toPx()), Size(abs(end - zero), size.height - 2.dp.toPx()))
                val mark = at(lengths.mark).coerceIn(1.dp.toPx(), size.width - 1.dp.toPx())
                if (lengths.mark != 0f) drawRect(ink, Offset(mark - 1.dp.toPx(), 0f), Size(2.dp.toPx(), size.height))
            },
    )
}

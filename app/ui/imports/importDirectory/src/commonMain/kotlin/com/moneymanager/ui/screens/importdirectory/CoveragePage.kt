package com.moneymanager.ui.screens.importdirectory

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.moneymanager.compose.filepicker.rememberMultipleBinaryFilePicker
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.presenter.imports.CoverageData
import com.moneymanager.presenter.imports.CoverageMode
import com.moneymanager.presenter.imports.CoverageRow
import com.moneymanager.presenter.imports.CoverageView
import com.moneymanager.presenter.imports.ReportRef
import com.moneymanager.presenter.imports.Runs
import com.moneymanager.presenter.imports.SourcePages
import com.moneymanager.presenter.imports.SourceRef
import com.moneymanager.presenter.imports.coverageView
import com.moneymanager.presenter.imports.coveredText
import com.moneymanager.presenter.imports.covering
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.dateText
import com.moneymanager.ui.components.CredentialsPrompt
import com.moneymanager.ui.components.Empty
import com.moneymanager.ui.components.FilterBar
import com.moneymanager.ui.components.LinkRow
import com.moneymanager.ui.components.PageColumn
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.PickerButton
import com.moneymanager.ui.components.PickerRow
import com.moneymanager.ui.components.PickerRows
import com.moneymanager.ui.components.Rule
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.components.forType
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.todayIn
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.time.Clock

private val NAME_WIDTH = 180.dp
private val UNTIL_WIDTH = 110.dp
private val BAR_HEIGHT = 16.dp
private val SHORTEST_BAR = 2.dp
private val TICK_ROOM = 48.dp

/** How many presses of an arrow key take a bar from its one end to the other. */
private const val KEY_STEPS = 50

/** Narrower than this the bar goes under its name, so it keeps the whole width. */
private val SIDE_BY_SIDE = 520.dp
private const val NO_YEAR = 0

/** What is listed: the sources of a row, of one day of it or all of them. */
private data class Chosen(
    val row: String,
    val day: LocalDate?,
)

@Composable
internal fun PaneScope.CoveragePage(
    pages: SourcePages,
    runs: Runs,
    vault: CredentialVault,
    today: LocalDate = remember { Clock.System.todayIn(TimeZoneContext.System.currentTimeZone()) },
) {
    val run by runs.state.collectAsState()
    val result by readCached("sources.coverage", pages, run.readKey) { pages.coverage() }
    CredentialsPrompt(vault)
    PageColumn {
        PageHeading("What is covered", back = back)
        RunLine(run) { open(ReportRef) }
        ReadContent(result) { data -> Coverage(data, runs, today) }
    }
}

@Composable
private fun PaneScope.Coverage(
    data: CoverageData,
    runs: Runs,
    today: LocalDate,
) {
    var mode by rememberSaveable { mutableStateOf(CoverageMode.ACCOUNT) }
    var search by rememberSaveable { mutableStateOf("") }
    var year by rememberSaveable { mutableStateOf(NO_YEAR) }
    var alone by rememberSaveable { mutableStateOf("") }
    var opened by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var chosen by remember { mutableStateOf<Chosen?>(null) }
    val files =
        rememberMultipleBinaryFilePicker(listOf("*/*")) { picked ->
            if (picked.isNotEmpty()) {
                runs.addFiles(picked.map { SourceFile(it.location, it.bytes) })
                open(ReportRef)
            }
        }
    val view = coverageView(data, today, mode, search, people, year.takeIf { it != NO_YEAR })
    if (data.coverage.sources.isEmpty()) {
        Empty("Nothing has been added yet. Add a file that your bank gave you.")
        return
    }
    FilterBar(search, { search = it }, "Find an account", choices = {
        PickerButton(mode.title, { _ ->
            PickerRows(CoverageMode.entries.map { PickerRow(it.title, marked = it == mode) { mode = it } })
        })
        PickerButton(if (year == NO_YEAR) "All years" else "$year", { query ->
            PickerRows(
                view.years
                    .reversed()
                    .filter { query in "$it" }
                    .map { PickerRow("$it", marked = it == year) { year = it } },
                pinned = listOf(PickerRow("All years", marked = year == NO_YEAR) { year = NO_YEAR }),
            )
        })
    })
    view.leftOut.forEach { Words(it, style = Theme.type.small, color = Theme.colours.quiet) }
    if (view.rows.isEmpty()) {
        Empty("Nothing matches")
        return
    }
    // A phone has room for one account at a time.
    val rows =
        if (Theme.smallScreen) {
            val shown = view.rows.firstOrNull { it.key == alone } ?: view.rows.first()
            PickerButton(shown.name, { query ->
                PickerRows(
                    view.rows.filter { it.name.contains(query, ignoreCase = true) }.map { row ->
                        PickerRow(row.name, marked = row.key == shown.key) { alone = row.key }
                    },
                )
            })
            listOf(shown)
        } else {
            view.rows
        }
    BoxWithConstraints {
        val stacked = maxWidth < SIDE_BY_SIDE.forType()
        val indent = if (stacked) 0.dp else NAME_WIDTH.forType()
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            DateLine(view, stacked)
            for (row in rows) {
                val open = row.key in opened || Theme.smallScreen
                val bars =
                    Bars(
                        view,
                        chosen,
                        onDay = { day, which -> chosen = Chosen(which.key, day) },
                        onName = {
                            if (row.kinds.isEmpty()) {
                                chosen = Chosen(row.key, null)
                            } else {
                                opened = if (row.key in opened) opened - row.key else opened + row.key
                            }
                        },
                    )
                BarRow(
                    row,
                    bars,
                    stacked,
                    if (row.kinds.isEmpty()) {
                        ""
                    } else if (open) {
                        "▾ "
                    } else {
                        "▸ "
                    },
                )
                ChosenSources(row, chosen, indent) { chosen = null }
                for (hole in row.holes) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = indent),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Words(hole.says, Modifier.weight(1f, fill = false), Theme.type.small, Theme.colours.wrong)
                        TextAction(
                            PageAction("Add", writes = true) {
                                // A download asks for what is new, so only what is missing at the end can come from it.
                                val connection = row.download?.takeIf { hole.gap.to >= today }
                                if (connection != null) {
                                    runs.download(strategies = setOf(connection))
                                    open(ReportRef)
                                } else {
                                    files.launch()
                                }
                            },
                            Modifier.semantics { contentDescription = "Add for ${row.name}: ${hole.says}" },
                        )
                    }
                }
                if (open) {
                    for (kind in row.kinds) {
                        BarRow(kind, bars.copy(onName = { chosen = Chosen(kind.key, null) }), stacked, "", nested = true)
                        ChosenSources(kind, chosen, indent) { chosen = null }
                    }
                }
                Rule()
            }
        }
    }
}

private data class Bars(
    val view: CoverageView,
    val chosen: Chosen?,
    val onDay: (LocalDate, CoverageRow) -> Unit,
    val onName: () -> Unit,
)

/** How far along the bars a day is, from 0 to 1. */
private fun CoverageView.along(day: LocalDate): Float {
    val days = (to.toEpochDays() - from.toEpochDays() + 1).toFloat()
    return ((day.toEpochDays() - from.toEpochDays()) / days).coerceIn(0f, 1f)
}

/** The dates over the bars. Marks that would run into the one before are left out. */
@Composable
private fun DateLine(
    view: CoverageView,
    stacked: Boolean,
) {
    Row(Modifier.fillMaxWidth()) {
        if (!stacked) Words("", Modifier.width(NAME_WIDTH.forType()))
        BoxWithConstraints(Modifier.weight(1f).height(18.dp.forType())) {
            var free: Dp = 0.dp
            val room = TICK_ROOM.forType()
            for (tick in view.ticks) {
                val at = maxWidth * view.along(tick.day)
                if (at < free || at + room > maxWidth) continue
                free = at + room
                Words(tick.label, Modifier.offset(x = at), Theme.type.small, Theme.colours.quiet, maxLines = 1)
            }
        }
        if (!stacked) Words("", Modifier.width(UNTIL_WIDTH.forType()))
    }
}

@Composable
private fun BarRow(
    row: CoverageRow,
    bars: Bars,
    stacked: Boolean,
    mark: String,
    nested: Boolean = false,
) {
    val name: @Composable (Modifier) -> Unit = { modifier ->
        Words(
            "$mark${row.name}",
            modifier.clickable(role = Role.Button, onClick = bars.onName).padding(start = if (nested) 16.dp else 0.dp),
            if (nested) Theme.type.small else Theme.type.name,
        )
    }
    if (stacked) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            name(Modifier.fillMaxWidth())
            Bar(row, bars, Modifier.fillMaxWidth())
            Words(row.until, style = Theme.type.small, color = Theme.colours.quiet)
        }
    } else {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            name(Modifier.width(NAME_WIDTH.forType()).padding(end = 12.dp))
            Bar(row, bars, Modifier.weight(1f))
            Words(row.until, Modifier.width(UNTIL_WIDTH.forType()).padding(start = 12.dp), Theme.type.small, Theme.colours.quiet)
        }
    }
}

@Composable
private fun Bar(
    row: CoverageRow,
    bars: Bars,
    modifier: Modifier,
) {
    val view = bars.view
    val colours = Theme.colours
    val days = view.to.toEpochDays() - view.from.toEpochDays() + 1
    val tapped by rememberUpdatedState(bars)
    val shown by rememberUpdatedState(row)
    val marked = bars.chosen?.takeIf { it.row == row.key }?.day
    // The day that the arrow keys are on, while the bar has the keyboard's focus.
    var focused by remember { mutableStateOf(false) }
    var at by remember(view.from, view.to) { mutableStateOf<LocalDate?>(null) }
    val pointed = at.takeIf { focused }
    Canvas(
        modifier
            .height(BAR_HEIGHT)
            .onFocusChanged { focused = it.isFocused }
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                val step = max(days / KEY_STEPS, 1)
                val from = at ?: view.to

                fun to(day: Long) {
                    at = LocalDate.fromEpochDays(day.coerceIn(view.from.toEpochDays(), view.to.toEpochDays()))
                }
                when (event.key) {
                    Key.DirectionLeft -> {
                        to(from.toEpochDays() - step)
                    }

                    Key.DirectionRight -> {
                        to(from.toEpochDays() + step)
                    }

                    Key.MoveHome -> {
                        to(view.from.toEpochDays())
                    }

                    Key.MoveEnd -> {
                        to(view.to.toEpochDays())
                    }

                    Key.Enter, Key.NumPadEnter, Key.Spacebar -> {
                        at?.let { tapped.onDay(it, shown) } ?: tapped.onName()
                    }

                    else -> {
                        return@onKeyEvent false
                    }
                }
                true
            }.focusable()
            .semantics {
                contentDescription = "Bar of ${row.name}" + pointed?.let { ", at ${dateText(it)}" }.orEmpty()
                onClick {
                    tapped.onName()
                    true
                }
            }.pointerInput(Unit) {
                detectTapGestures { at ->
                    val span = tapped.view
                    val length = span.to.toEpochDays() - span.from.toEpochDays() + 1
                    val day = (at.x / size.width * length).toLong().coerceIn(0, length - 1)
                    tapped.onDay(LocalDate.fromEpochDays(span.from.toEpochDays() + day), shown)
                }
            },
    ) {
        fun block(
            from: LocalDate,
            to: LocalDate,
            colour: Color,
        ) {
            if (to < view.from || from > view.to) return
            val left = view.along(from) * size.width
            val right = ((to.toEpochDays() + 1 - view.from.toEpochDays()).toFloat() / days).coerceIn(0f, 1f) * size.width
            drawRect(colour, Offset(left, 0f), Size(max(right - left, SHORTEST_BAR.toPx()), size.height))
        }
        drawRoundRect(colours.chosen, cornerRadius = CornerRadius(2.dp.toPx()))
        row.holes.forEach { block(it.gap.from, it.gap.to, colours.wrongSheet) }
        row.stretches.forEach { block(it.from, it.to, if (it.depth > 1) colours.ink else colours.accent) }

        fun mark(
            day: LocalDate,
            colour: Color,
        ) {
            val x = (view.along(day) * size.width).roundToInt().toFloat()
            drawRect(colour, Offset(x, -2.dp.toPx()), Size(2.dp.toPx(), size.height + 4.dp.toPx()))
        }
        marked?.let { mark(it, colours.wrong) }
        pointed?.let { mark(it, colours.ink) }
        if (focused) drawRect(colours.accent, style = Stroke(2.dp.toPx()))
    }
}

/** The sources of the chosen row, which lead to their pages. */
@Composable
private fun PaneScope.ChosenSources(
    row: CoverageRow,
    chosen: Chosen?,
    indent: Dp,
    close: () -> Unit,
) {
    if (chosen == null || chosen.row != row.key) return
    val sources = row.covering(chosen.day)
    Column(Modifier.fillMaxWidth().padding(start = indent)) {
        val of = chosen.day?.let { "of ${dateText(it)}" } ?: "of ${row.name}"
        Words(
            if (sources.isEmpty()) "No source $of" else "Sources $of",
            style = Theme.type.small,
            color = Theme.colours.quiet,
        )
        for (source in sources) {
            LinkRow(source.name, { open(SourceRef(source.source)) })
            Words(coveredText(source.from, source.to), style = Theme.type.small, color = Theme.colours.quiet)
        }
        TextAction(PageAction("Close", run = close))
    }
}

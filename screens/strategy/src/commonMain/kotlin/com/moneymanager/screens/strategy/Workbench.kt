package com.moneymanager.screens.strategy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.moneymanager.core.strategy.Strategy
import com.moneymanager.core.strategy.Value
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.strategy.Changed
import com.moneymanager.pages.strategy.EditorSession
import com.moneymanager.pages.strategy.EditorState
import com.moneymanager.pages.strategy.PartUse
import com.moneymanager.pages.strategy.RecordPart
import com.moneymanager.pages.strategy.RowDetail
import com.moneymanager.pages.strategy.RowFilter
import com.moneymanager.pages.strategy.RowStanding
import com.moneymanager.pages.strategy.RowView
import com.moneymanager.pages.strategy.RuleList
import com.moneymanager.pages.strategy.formatAdvice
import com.moneymanager.pages.strategy.withCellCondition
import com.moneymanager.pages.strategy.withDateFrom
import com.moneymanager.pages.strategy.withPartOf
import com.moneymanager.pages.strategy.withRuleForRows
import com.moneymanager.screens.parts.Choices
import com.moneymanager.screens.parts.Empty
import com.moneymanager.screens.parts.Icon
import com.moneymanager.screens.parts.PickerButton
import com.moneymanager.screens.parts.PickerRow
import com.moneymanager.screens.parts.PickerRows
import com.moneymanager.screens.parts.Section
import com.moneymanager.screens.parts.Symbol
import com.moneymanager.screens.parts.Table
import com.moneymanager.screens.parts.TableColumn
import com.moneymanager.screens.parts.TextAction
import com.moneymanager.screens.parts.Theme
import com.moneymanager.screens.parts.UprightRule
import com.moneymanager.screens.parts.Words

/** How many of the sample's columns the list of rows shows. The record shows them all. */
private const val LISTED_COLUMNS = 3

private enum class Part(
    val title: String,
) {
    ROWS("Rows"),
    RULES("Rules"),
    RECORD("Row"),
}

/** The rows, the rules and the record that they make of the chosen row. A phone shows one of the three at a time. */
@Composable
internal fun Workbench(
    state: EditorState,
    session: EditorSession,
    textRules: Boolean,
    wide: Boolean,
) {
    if (wide) {
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) { if (textRules) Lines(state) else Rows(state, session) {} }
            UprightRule()
            Box(Modifier.weight(1.2f)) { Rules(state, session, textRules) }
            UprightRule()
            Box(Modifier.weight(1f)) { Record(state, session) }
        }
    } else {
        var part by rememberSaveable { mutableStateOf(Part.ROWS) }
        Column(Modifier.fillMaxSize()) {
            Choices(Part.entries, part, { part = it }, { it.title }, Modifier.padding(horizontal = 20.dp))
            when (part) {
                Part.ROWS -> if (textRules) Lines(state) else Rows(state, session) { part = Part.RECORD }
                Part.RULES -> Rules(state, session, textRules)
                Part.RECORD -> Record(state, session) { part = Part.RULES }
            }
        }
    }
}

@Composable
private fun Rules(
    state: EditorState,
    session: EditorSession,
    textRules: Boolean,
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
        RuleListEditor(state, session, if (textRules) RuleList.Text else RuleList.Records)
    }
}

@Composable
internal fun Rows(
    state: EditorState,
    session: EditorSession,
    onChosen: () -> Unit,
) {
    val reading = state.shown
    if (reading == null) {
        Empty("There is no ${if (state.draft?.api != null) "download" else "file"} to show ${state.what}s of.", Modifier.padding(16.dp))
        return
    }
    val changed = state.changes?.rows.orEmpty()
    val ruled = state.rule.takeIf { state.list == state.records }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        PickerButton(
            state.filter.label(state),
            rows = {
                PickerRows(
                    RowFilter.entries.map { filter ->
                        PickerRow(filter.label(state), marked = filter == state.filter) { session.filter(filter) }
                    },
                )
            },
        )
        val number =
            TableColumn<RowView>(state.what.replaceFirstChar { it.uppercase() }, weight = 0.8f) { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Mark(row, row.row in changed)
                    Words(
                        "${row.number}",
                        style = Theme.type.small,
                        color = if (ruled != null && ruled in row.rules) Theme.colours.accent else Theme.colours.quiet,
                    )
                }
            }
        val cells =
            reading.columns.take(LISTED_COLUMNS).mapIndexed { index, name ->
                TableColumn<RowView>(name) { row ->
                    Words(
                        row.cells.getOrElse(index) { "" },
                        style = Theme.type.small,
                        color = if (ruled != null && ruled in row.rules) Theme.colours.accent else Theme.colours.ink,
                        maxLines = 1,
                    )
                }
            }
        Table(
            listOf(number) + cells,
            state.rows,
            key = { it.row },
            modifier = Modifier.fillMaxSize(),
            chosen = state.chosenRow,
            onChoose = {
                session.chooseRow(it.row)
                onChosen()
            },
        )
    }
}

private fun RowFilter.label(state: EditorState): String {
    val reading = state.shown
    return when (this) {
        RowFilter.ALL -> "All ${reading?.rows?.size ?: 0} ${state.what}${if (reading?.rows?.size == 1) "" else "s"}"
        RowFilter.LEFT_OUT -> "${reading?.leftOut ?: 0} left out"
        RowFilter.UNREADABLE -> "${reading?.unreadable ?: 0} that can't be read"
        RowFilter.CHANGED -> "${state.changes?.rows?.size ?: 0} changed since saved"
    }
}

@Composable
private fun Mark(
    row: RowView,
    changed: Boolean,
) {
    val [icon, says] =
        when {
            row.standing == RowStanding.UNREADABLE -> Icon.WARNING to "Can't be read"
            changed -> Icon.ARROW_RIGHT to "Changed since saved"
            row.standing == RowStanding.LEFT_OUT -> Icon.CIRCLE to "Left out"
            row.standing == RowStanding.NOTHING -> Icon.DASH to "Nothing made of it"
            else -> Icon.TICK to "Read"
        }
    val color =
        when {
            row.standing == RowStanding.UNREADABLE -> Theme.colours.wrong
            changed -> Theme.colours.doubt
            else -> Theme.colours.quiet
        }
    Symbol(icon, color, Modifier.semantics { contentDescription = says }, 12.dp)
}

/** The lines of a PDF, or above a table, each with the rules that fit it. */
@Composable
private fun Lines(state: EditorState) {
    val lines = state.reading?.lines.orEmpty()
    if (lines.isEmpty()) {
        Empty("There are no lines of text to show.", Modifier.padding(16.dp))
        return
    }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp)) {
        val missed = lines.count { it.missed }
        if (missed > 0) {
            item {
                val what = if (missed == 1) "1 line with an amount is" else "$missed lines with an amount are"
                Words("? $what caught by no rule", style = Theme.type.small, color = Theme.colours.doubt)
            }
        }
        items(lines) { line ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val chosen = state.list == RuleList.Text && state.rule in line.rules
                val mark = if (line.missed) "?" else line.rules.joinToString { "${it + 1}" }
                val marked = if (line.missed) Theme.colours.doubt else Theme.colours.accent
                Words(mark, Modifier.width(28.dp), Theme.type.small, marked)
                Words(line.text, Modifier.fillMaxWidth(), Theme.type.small, if (chosen) Theme.colours.accent else Theme.colours.ink)
            }
        }
    }
}

/** What the chosen row becomes, each part with the number of the rule that gave it. */
@Composable
internal fun Record(
    state: EditorState,
    session: EditorSession,
    onRule: () -> Unit = {},
) {
    val detail = state.chosenRow?.let { state.shown?.detail(it) }
    if (detail == null) {
        Empty("Choose ${if (state.what == "item") "an item" else "a row"} to see what it becomes.", Modifier.padding(16.dp))
        return
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Section("${state.what.replaceFirstChar { it.uppercase() }} ${detail.row.number}") { Cells(detail, state, session, onRule) }
        Section(detail.title(), Modifier.padding(top = 14.dp)) {
            if (detail.joined >
                1
            ) {
                Words("One record with ${detail.joined - 1} other ${state.what}s.", style = Theme.type.small, color = Theme.colours.quiet)
            }
            detail.parts.forEach { part ->
                PartLine(part, chosen = state.list == state.records && part.rule == state.rule) {
                    session.chooseRule(state.records, part.rule)
                    onRule()
                }
            }
        }
    }
}

private fun RowDetail.title(): String =
    when (row.standing) {
        RowStanding.READ -> "Becomes"
        RowStanding.LEFT_OUT -> "Is left out"
        RowStanding.UNREADABLE -> "Can't be read"
        RowStanding.NOTHING -> "No rule gave it any lines"
    }

@Composable
private fun Cells(
    detail: RowDetail,
    state: EditorState,
    session: EditorSession,
    onRule: () -> Unit,
) {
    val columns = state.shown?.columns.orEmpty()
    // The fields of a download have longer names than the columns of a file.
    val nameWeight = if (state.draft?.api != null) 1.6f else 1f
    // The column a part of whose cell is being taken.
    var taking by remember(detail.row.row) { mutableStateOf<Int?>(null) }
    columns.forEachIndexed { index, name ->
        val used = index in detail.used
        val cell = detail.row.cells.getOrElse(index) { "" }
        Row(Modifier.padding(vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Words(name, Modifier.weight(nameWeight), Theme.type.small, Theme.colours.quiet)
            Words(cell, Modifier.weight(2f), Theme.type.small, if (used) Theme.colours.accent else Theme.colours.ink)
            UseCell(state, session, name, cell, onTakePart = { taking = index }, onRule = onRule)
        }
        if (taking == index) {
            TakePart(state, session, name, cell) {
                taking = null
                onRule()
            }
        }
    }
}

/** What can be made of a cell: a condition, a rule, a date or a part of it. */
@Composable
private fun UseCell(
    state: EditorState,
    session: EditorSession,
    column: String,
    cell: String,
    onTakePart: () -> Unit,
    onRule: () -> Unit,
) {
    val chosen = state.rule.takeIf { state.list == state.records }

    fun make(change: Strategy.() -> Changed) {
        session.make(state.records, change)
        onRule()
    }
    PickerButton(
        "Use",
        rows = {
            val formats = if (cell.isBlank()) emptyList() else state.dateFormats(column)
            PickerRows(
                emptyList(),
                pinned =
                    listOfNotNull(
                        PickerRow("Make a condition of this") { make { withCellCondition(state.records, chosen, column, cell) } },
                        PickerRow("Add a rule for rows like this") { make { withRuleForRows(state.records, column, cell) } },
                        PickerRow("Use a part of it") { onTakePart() }.takeIf { cell.isNotBlank() },
                    ) +
                        formats.map { format ->
                            PickerRow("Read this as a date, $format") { make { withDateFrom(state.records, chosen, column, format) } }
                        },
            )
        },
        modifier = Modifier.semantics { contentDescription = "Use $column" },
    )
}

/** Changes the draft, and chooses the rule that was changed. */
private fun EditorSession.make(
    list: RuleList,
    change: Strategy.() -> Changed,
) {
    var rule: Int? = null
    this.change { strategy -> strategy.change().also { rule = it.rule }.strategy }
    chooseRule(list, rule)
}

/** The formats that read every date of [column], where the chosen row's cell is one. */
private fun EditorState.dateFormats(column: String): List<String> {
    val value = Value.Time(Value.Text("{$column}"), emptyList())
    return shown
        ?.formatAdvice(value, 0)
        ?.fitting
        .orEmpty()
        .take(OFFERED_FORMATS)
}

private const val OFFERED_FORMATS = 3

@Composable
private fun TakePart(
    state: EditorState,
    session: EditorSession,
    column: String,
    cell: String,
    onDone: () -> Unit,
) {
    SelectPart(cell) { span ->
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            PartUse.entries.forEach { use ->
                TextAction(
                    PageAction("${use.label} from it", enabled = span != null) {
                        val chosen = state.rule.takeIf { state.list == state.records }
                        span?.let { part -> session.make(state.records) { withPartOf(state.records, chosen, column, cell, part, use) } }
                        onDone()
                    },
                )
            }
        }
    }
}

@Composable
private fun PartLine(
    part: RecordPart,
    chosen: Boolean,
    onRule: () -> Unit,
) {
    Row(Modifier.padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Words(part.label, style = Theme.type.small, color = Theme.colours.quiet)
            Words(part.value, color = if (chosen) Theme.colours.accent else Theme.colours.ink)
        }
        part.rule?.let { RuleNumber(it, onRule) }
    }
}

/** What a row of the sample is called: an item, for an API. */
private val EditorState.what: String get() = if (draft?.api != null) "item" else "row"

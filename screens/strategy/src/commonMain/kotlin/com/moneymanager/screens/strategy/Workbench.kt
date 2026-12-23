package com.moneymanager.screens.strategy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.moneymanager.pages.strategy.EditorSession
import com.moneymanager.pages.strategy.EditorState
import com.moneymanager.pages.strategy.RecordPart
import com.moneymanager.pages.strategy.RowDetail
import com.moneymanager.pages.strategy.RowFilter
import com.moneymanager.pages.strategy.RowStanding
import com.moneymanager.pages.strategy.RowView
import com.moneymanager.pages.strategy.RuleList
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
    val draft = state.draft ?: return
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
        when {
            textRules -> {
                RuleListEditor(state, session, RuleList.Text)
            }

            draft.api != null -> {
                draft.requests.forEachIndexed { index, request ->
                    Section(request.name) { RuleListEditor(state, session, RuleList.Request(index)) }
                }
            }

            else -> {
                RuleListEditor(state, session, RuleList.Records)
            }
        }
    }
}

@Composable
private fun Rows(
    state: EditorState,
    session: EditorSession,
    onChosen: () -> Unit,
) {
    val reading = state.reading
    if (reading == null) {
        Empty("There is no file to show rows of.", Modifier.padding(16.dp))
        return
    }
    val changed = state.changes?.rows.orEmpty()
    val ruled = state.rule.takeIf { state.list == RuleList.Records }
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
            TableColumn<RowView>("Row", weight = 0.8f) { row ->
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
    val reading = state.reading
    return when (this) {
        RowFilter.ALL -> "All ${reading?.rows?.size ?: 0} rows"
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
        items(lines) { line ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val chosen = state.list == RuleList.Text && state.rule in line.rules
                Words(line.rules.joinToString { "${it + 1}" }, Modifier.width(28.dp), Theme.type.small, Theme.colours.accent)
                Words(line.text, Modifier.fillMaxWidth(), Theme.type.small, if (chosen) Theme.colours.accent else Theme.colours.ink)
            }
        }
    }
}

/** What the chosen row becomes, each part with the number of the rule that gave it. */
@Composable
private fun Record(
    state: EditorState,
    session: EditorSession,
    onRule: () -> Unit = {},
) {
    val detail = state.chosenRow?.let { state.reading?.detail(it) }
    if (detail == null) {
        Empty("Choose a row to see what it becomes.", Modifier.padding(16.dp))
        return
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Section("Row ${detail.row.number}") { Cells(detail, state.reading?.columns.orEmpty()) }
        Section(detail.title(), Modifier.padding(top = 14.dp)) {
            if (detail.joined >
                1
            ) {
                Words("One record with ${detail.joined - 1} other rows.", style = Theme.type.small, color = Theme.colours.quiet)
            }
            detail.parts.forEach { part ->
                PartLine(part, chosen = state.list == RuleList.Records && part.rule == state.rule) {
                    session.chooseRule(RuleList.Records, part.rule)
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
    columns: List<String>,
) {
    columns.forEachIndexed { index, name ->
        val used = index in detail.used
        Row(Modifier.padding(vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Words(name, Modifier.weight(1f), Theme.type.small, Theme.colours.quiet)
            Words(
                detail.row.cells.getOrElse(index) { "" },
                Modifier.weight(2f),
                Theme.type.small,
                if (used) Theme.colours.accent else Theme.colours.ink,
            )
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

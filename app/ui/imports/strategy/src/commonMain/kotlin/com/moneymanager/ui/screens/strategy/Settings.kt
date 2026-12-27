package com.moneymanager.ui.screens.strategy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.domain.model.rules.FileKind
import com.moneymanager.domain.model.rules.Recognise
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.strategy.EditorSession
import com.moneymanager.presenter.strategy.EditorState
import com.moneymanager.presenter.strategy.RuleList
import com.moneymanager.presenter.strategy.movedLine
import com.moneymanager.presenter.strategy.names
import com.moneymanager.presenter.strategy.orderedLines
import com.moneymanager.ui.components.Field
import com.moneymanager.ui.components.PageColumn
import com.moneymanager.ui.components.PickerButton
import com.moneymanager.ui.components.PickerRow
import com.moneymanager.ui.components.PickerRows
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.TextArea
import com.moneymanager.ui.components.TextInput
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words

/** The sections that are forms rather than rules. */
@Composable
internal fun Settings(
    section: EditorSection,
    state: EditorState,
    session: EditorSession,
) {
    val strategy = state.draft ?: return
    when (section) {
        EditorSection.WHICH_FILES -> {
            WhichFiles(strategy, state, session)
        }

        EditorSection.QUERY -> {
            TextArea(
                strategy.query.orEmpty(),
                { typed -> session.change { it.copy(query = typed.ifBlank { null }) } },
                "Query",
                hint = "One SELECT. Its result is the rows.",
            )
            Tables(state, session)
        }

        EditorSection.ORDER -> {
            LinesOrder(strategy, session)
        }

        EditorSection.ABOUT -> {
            About(strategy, state, session)
        }

        // Drawn by the workbench, the requests' pane and the server's page.
        EditorSection.RULES, EditorSection.TEXT, EditorSection.REQUESTS, EditorSection.SERVER -> {}
    }
}

/** The strategy's file, which holds everything that a strategy can say. */
@Composable
internal fun TextEditor(
    state: EditorState,
    session: EditorSession,
) {
    PageColumn(Modifier.fillMaxSize()) {
        state.textProblems.forEach { problem ->
            val where = problem.line?.let { "Line $it: " }.orEmpty()
            Words(where + problem.toString(), style = Theme.type.small, color = Theme.colours.wrong)
        }
        state.problems.takeIf { state.textProblems.isEmpty() }?.forEach {
            Words(it.toString(), style = Theme.type.small, color = Theme.colours.wrong)
        }
        TextArea(state.text.orEmpty(), session::typeText, "The strategy's file")
    }
}

@Composable
private fun WhichFiles(
    strategy: Strategy,
    state: EditorState,
    session: EditorSession,
) {
    val recognise = strategy.recognise ?: return
    val inFile = state.reading?.columns.orEmpty()

    fun change(changed: Recognise) = session.change { it.copy(recognise = changed) }

    Words("Kind: ${recognise.kind.name}", style = Theme.type.name)
    state.fits?.let { fits ->
        Words(if (fits) "This file fits" else "This file doesn't fit", color = if (fits) Theme.colours.ink else Theme.colours.wrong)
    }
    if (state.otherFits.isNotEmpty()) {
        Words(
            "Also fits: ${state.otherFits.joinToString()}. The app then asks which to use.",
            style = Theme.type.small,
            color = Theme.colours.doubt,
        )
    }
    if (recognise.kind == FileKind.SQLITE) {
        val offered = state.tables.map { it.name } - recognise.tables.toSet()
        Names("Tables", recognise.tables, offered, "Add a table") { change(recognise.copy(tables = it)) }
    } else {
        Names("Must have", recognise.columns, inFile - recognise.columns.toSet() - recognise.optional.toSet(), "Add a column") {
            change(recognise.copy(columns = it))
        }
        Names("May have", recognise.optional, inFile - recognise.columns.toSet() - recognise.optional.toSet(), "Add an optional column") {
            change(recognise.copy(optional = it))
        }
        val unknown = inFile.filter { it.isNotEmpty() && it !in recognise.columns && it !in recognise.optional }
        if (unknown.isNotEmpty()) {
            Words("In the file, and in neither: ${unknown.joinToString()}", style = Theme.type.small, color = Theme.colours.doubt)
            TextAction(PageAction("Add them to May have") { change(recognise.copy(optional = recognise.optional + unknown)) })
        }
    }
    if (recognise.kind == FileKind.EXCEL) {
        TextInput(recognise.sheet.orEmpty(), { change(recognise.copy(sheet = it.ifBlank { null })) }, "Sheet", placeholder = "Any")
    }
    Words("And", style = Theme.type.heading)
    CompositionLocalProvider(LocalEditing provides Editing(state.names(RuleList.Records))) {
        ConditionsEditor(recognise.conditions) { change(recognise.copy(conditions = it)) }
    }
}

/** A list of names, each of which can be taken away, and one added that is offered or typed. */
@Composable
internal fun Names(
    label: String,
    names: List<String>,
    offered: List<String>,
    add: String,
    onChange: (List<String>) -> Unit,
) {
    Field(label) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            names.forEach { name ->
                PickerButton(
                    name,
                    rows = { PickerRows(emptyList(), pinned = listOf(PickerRow("Remove $name") { onChange(names - name) })) },
                )
            }
            PickerButton(
                add,
                rows = { query ->
                    val typed = query.trim()
                    PickerRows(
                        offered.filter { it.isNotEmpty() && it.contains(typed, ignoreCase = true) }.map { column ->
                            PickerRow(column) { onChange(names + column) }
                        },
                        pinned =
                            listOfNotNull(
                                PickerRow("Add \"$typed\"") { onChange(names + typed) }.takeIf { typed.isNotEmpty() && typed !in names },
                            ),
                    )
                },
            )
        }
    }
}

@Composable
private fun LinesOrder(
    strategy: Strategy,
    session: EditorSession,
) {
    val names = strategy.orderedLines()
    Words(
        "Money moves from the lines that give to those that receive. This only matters where a record has a third account.",
        style = Theme.type.small,
        color = Theme.colours.quiet,
    )
    if (names.isEmpty()) Words("No rule gives any lines.")
    names.forEachIndexed { index, name ->
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            Words("${index + 1}. $name", style = Theme.type.name)
            TextAction(PageAction("Up", enabled = index > 0) { session.change { it.movedLine(name, -1) } })
            TextAction(PageAction("Down", enabled = index < names.lastIndex) { session.change { it.movedLine(name, 1) } })
        }
    }
}

@Composable
private fun About(
    strategy: Strategy,
    state: EditorState,
    session: EditorSession,
) {
    Words("Name: ${strategy.name}", style = Theme.type.name)
    TextInput(strategy.institution.orEmpty(), { typed -> session.change { it.copy(institution = typed.ifBlank { null }) } }, "Institution")
    TextInput(
        strategy.comparison.orEmpty(),
        { typed -> session.change { it.copy(comparison = typed.ifBlank { null }) } },
        "Compared as",
        hint = "For a program whose files are only compared with ours, and never counted",
    )
    TextInput(
        strategy.settings.matchingWindow
            ?.toString()
            .orEmpty(),
        { typed ->
            if (typed.all { it.isDigit() } && typed.length < 4) {
                session.change { it.copy(settings = it.settings.copy(matchingWindow = typed.toIntOrNull())) }
            }
        },
        "Business days apart that two records may be matched",
        placeholder = "As usual",
    )
    Words(
        if (state.samples.isEmpty()) "Nothing has been read with it." else "Read: ${state.samples.joinToString { it.name }}",
        style = Theme.type.small,
        color = Theme.colours.quiet,
    )
}

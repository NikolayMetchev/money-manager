package com.moneymanager.ui.screens.strategy

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.moneymanager.csvimporter.Problem
import com.moneymanager.domain.model.rules.Rule
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.strategy.EditorSession
import com.moneymanager.presenter.strategy.EditorState
import com.moneymanager.presenter.strategy.RuleChange
import com.moneymanager.presenter.strategy.RuleList
import com.moneymanager.presenter.strategy.RuleUse
import com.moneymanager.presenter.strategy.Slot
import com.moneymanager.presenter.strategy.additions
import com.moneymanager.presenter.strategy.blocks
import com.moneymanager.presenter.strategy.changed
import com.moneymanager.presenter.strategy.formatAdvice
import com.moneymanager.presenter.strategy.givenView
import com.moneymanager.presenter.strategy.holdsFor
import com.moneymanager.presenter.strategy.ifInWords
import com.moneymanager.presenter.strategy.inWords
import com.moneymanager.presenter.strategy.names
import com.moneymanager.presenter.strategy.renamedLine
import com.moneymanager.presenter.strategy.rulesOf
import com.moneymanager.presenter.strategy.textOn
import com.moneymanager.ui.components.PickerButton
import com.moneymanager.ui.components.PickerRow
import com.moneymanager.ui.components.PickerRows
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.TextInput
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.components.Rule as Line

private fun RuleList.path(index: Int): String =
    when (this) {
        RuleList.Records -> "rules[$index]"
        RuleList.Text -> "text[$index]"
        is RuleList.Request -> "requests[${this.index}].rules[$index]"
    }

/** The number of a rule, which leads to it. */
@Composable
internal fun RuleNumber(
    rule: Int,
    onChoose: () -> Unit,
) {
    Words(
        "rule ${rule + 1}",
        Modifier.clickable(role = Role.Button, onClick = onChoose).padding(2.dp),
        Theme.type.small,
        Theme.colours.accent,
    )
}

/** One list of rules, the same for a file's rows, a PDF's lines and a request's items. */
@Composable
internal fun RuleListEditor(
    state: EditorState,
    session: EditorSession,
    list: RuleList,
) {
    val rules = state.draft?.rulesOf(list).orEmpty()
    val use =
        state.shown
            ?.takeIf { list == state.records || list == RuleList.Text }
            ?.ruleUse(textRules = list == RuleList.Text)
    rules.forEachIndexed { index, rule ->
        val problems = state.problems.filter { it.path == list.path(index) || it.path.startsWith(list.path(index) + ".") }
        val chosen = state.list == list && state.rule == index
        RuleCard(
            state,
            session,
            list,
            index,
            rule,
            // It stays open while something in it is missing.
            open = chosen || problems.isNotEmpty() || rule.then.blocks().isEmpty(),
            use = use?.let { it[index] ?: RuleUse(0, false) },
            problems = problems,
            onToggle = { session.chooseRule(list, if (chosen) null else index) },
        ) { change ->
            session.change { it.changed(list, change) }
            when (change) {
                // What is chosen stays with its rule.
                is RuleChange.Move -> {
                    session.chooseRule(list, (index + change.by).coerceIn(rules.indices))
                }

                is RuleChange.Copy -> {
                    session.chooseRule(list, index + 1)
                }

                is RuleChange.Remove -> {
                    state.rule?.takeIf { it != index }?.let { session.chooseRule(list, if (it > index) it - 1 else it) }
                        ?: session.chooseRule(list, null)
                }

                else -> {}
            }
        }
    }
    TextAction(
        PageAction("Add a rule") {
            session.change { it.changed(list, RuleChange.Add) }
            session.chooseRule(list, rules.size)
        },
    )
}

/** What the form of the rule numbered [index] knows: the columns, and what the chosen row holds. */
@Composable
private fun editing(
    state: EditorState,
    list: RuleList,
    index: Int,
): Editing {
    val names = state.names(list)
    val noun = if (state.draft?.api != null) "field" else "column"
    // A text rule reads lines rather than rows.
    val reading = state.shown.takeIf { list == state.records }
    val row = state.chosenRow
    return remember(reading, row, index, names, noun) {
        if (reading == null) {
            Editing(names, noun = noun)
        } else {
            val number = reading.rows.firstOrNull { it.row == row }?.number
            Editing(
                names,
                given = { value, kind -> row?.let { reading.givenView(it, value, index, kind) }?.inWords(number ?: 0, reading.what) },
                read = { value -> row?.let { reading.textOn(it, value, index) } },
                advice = { time -> reading.formatAdvice(time, index) },
                holds = { conditions -> reading.holdsFor(conditions, index) },
                noun = noun,
            )
        }
    }
}

@Composable
private fun RuleCard(
    state: EditorState,
    session: EditorSession,
    list: RuleList,
    index: Int,
    rule: Rule,
    open: Boolean,
    use: RuleUse?,
    problems: List<Problem>,
    onToggle: () -> Unit,
    onChange: (RuleChange) -> Unit,
) {
    fun replace(changed: Rule) = onChange(RuleChange.Replace(index, changed))
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClickLabel = if (open) "Close" else "Open", onClick = onToggle)
                .semantics { contentDescription = "Rule ${index + 1}" },
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Words("${index + 1}", style = Theme.type.heading, color = Theme.colours.accent)
            Words(rule.name ?: rule.ifInWords(), Modifier.weight(1f), Theme.type.name)
            use?.let {
                Words(
                    it.inWords(state.shown?.what ?: "row"),
                    style = Theme.type.small,
                    color = if (it.rows == 0) Theme.colours.wrong else Theme.colours.quiet,
                )
            }
        }
        if (open) {
            problems.forEach { Words(it.message, style = Theme.type.small, color = Theme.colours.wrong) }
            CompositionLocalProvider(LocalEditing provides editing(state, list, index)) {
                OpenRule(state, session, list, rule, ::replace)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                TextAction(PageAction("Move up") { onChange(RuleChange.Move(index, -1)) })
                TextAction(PageAction("Move down") { onChange(RuleChange.Move(index, 1)) })
                TextAction(PageAction("Copy") { onChange(RuleChange.Copy(index)) })
                TextAction(PageAction("Remove rule") { onChange(RuleChange.Remove(index)) })
            }
        } else {
            if (rule.name != null) Words(rule.ifInWords(), style = Theme.type.small, color = Theme.colours.quiet, maxLines = 1)
            Words(rule.summary(), style = Theme.type.small, color = Theme.colours.quiet, maxLines = 2)
        }
        Line()
    }
}

@Composable
private fun OpenRule(
    state: EditorState,
    session: EditorSession,
    list: RuleList,
    rule: Rule,
    replace: (Rule) -> Unit,
) {
    val textRule = list == RuleList.Text
    TextInput(rule.name.orEmpty(), { replace(rule.copy(name = it.ifBlank { null })) }, "Name")
    Words("If", style = Theme.type.heading)
    ConditionsEditor(rule.conditions) { replace(rule.copy(conditions = it)) }
    Words("Then", style = Theme.type.heading)
    val kinds =
        state.draft
            ?.rulesOf(list)
            .orEmpty()
            .flatMap { it.then.lines.entries }
            .mapNotNull { [name, line] -> line.standing?.let { it to name } }
            .groupBy({ it.first }, { it.second })
            .mapValues { it.value.distinct().size }
    rule.then.blocks().forEach { block ->
        val name = block.line
        val standing = name?.let { rule.then.lines[it]?.standing }
        BlockEditor(
            block,
            rule.then,
            rename =
                name?.takeIf { (kinds[standing] ?: 0) > 1 }?.let { from ->
                    { to -> session.change { it.renamedLine(list, from, to) } }
                },
        ) { replace(rule.copy(then = it)) }
    }
    PickerButton(
        "Add to Then",
        rows = { query ->
            PickerRows(
                rule.then
                    .additions(textRule)
                    .filter { it.label.contains(query, ignoreCase = true) }
                    .map { addition -> PickerRow(addition.label) { replace(rule.copy(then = addition.add(rule.then))) } },
            )
        },
    )
}

private fun Rule.summary(): String =
    then
        .blocks()
        .flatMap { block ->
            block.slots
                .mapNotNull { slot ->
                    when (slot) {
                        is Slot.Values -> "${slot.label}: ${slot.value.inWords()}"
                        is Slot.Named -> "${slot.name}: ${slot.value.inWords()}"
                        is Slot.Plain -> "${slot.label}: ${slot.text}".takeIf { slot.text.isNotEmpty() }
                        is Slot.Flag -> slot.label.takeIf { slot.ticked }
                        is Slot.Choice -> null
                    }
                }.ifEmpty { listOfNotNull(block.title) }
        }.joinToString("  ·  ")
        .ifEmpty { "Nothing yet" }

private fun RuleUse.inWords(what: String): String =
    when {
        rows == 0 -> "applies to no $what"
        alwaysSaidFirst -> "earlier rules always say this first"
        rows == 1 -> "applies to 1 $what"
        else -> "applies to $rows ${what}s"
    }

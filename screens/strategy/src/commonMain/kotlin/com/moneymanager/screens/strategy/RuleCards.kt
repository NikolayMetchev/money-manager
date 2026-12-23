package com.moneymanager.screens.strategy

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.moneymanager.core.strategy.Problem
import com.moneymanager.core.strategy.Rule
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.strategy.EditorSession
import com.moneymanager.pages.strategy.EditorState
import com.moneymanager.pages.strategy.RuleChange
import com.moneymanager.pages.strategy.RuleList
import com.moneymanager.pages.strategy.RuleUse
import com.moneymanager.pages.strategy.Slot
import com.moneymanager.pages.strategy.additions
import com.moneymanager.pages.strategy.changed
import com.moneymanager.pages.strategy.ifInWords
import com.moneymanager.pages.strategy.inWords
import com.moneymanager.pages.strategy.otherParts
import com.moneymanager.pages.strategy.rulesOf
import com.moneymanager.pages.strategy.slots
import com.moneymanager.screens.parts.PickerButton
import com.moneymanager.screens.parts.PickerRow
import com.moneymanager.screens.parts.PickerRows
import com.moneymanager.screens.parts.TextAction
import com.moneymanager.screens.parts.TextInput
import com.moneymanager.screens.parts.Theme
import com.moneymanager.screens.parts.Words
import com.moneymanager.screens.parts.Rule as Line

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
        if (list is RuleList.Request) {
            null
        } else {
            state.reading?.ruleUse(textRules = list == RuleList.Text)
        }
    rules.forEachIndexed { index, rule ->
        val problems = state.problems.filter { it.path == list.path(index) || it.path.startsWith(list.path(index) + ".") }
        val chosen = state.list == list && state.rule == index
        RuleCard(
            index,
            rule,
            // It stays open while something in it is missing.
            open = chosen || problems.isNotEmpty() || (rule.then.slots().isEmpty() && rule.then.otherParts().isEmpty()),
            use = use?.let { it[index] ?: RuleUse(0, false) },
            problems = problems,
            textRule = list == RuleList.Text,
            columns = state.columns(),
            onToggle = { session.chooseRule(list, if (chosen) null else index) },
        ) { change ->
            session.change { it.changed(list, change) }
            if (change is RuleChange.Move) session.chooseRule(list, (index + change.by).coerceIn(rules.indices))
            if (change is RuleChange.Remove) session.chooseRule(list, null)
        }
    }
    TextAction(
        PageAction("Add a rule") {
            session.change { it.changed(list, RuleChange.Add) }
            session.chooseRule(list, rules.size)
        },
    )
}

/** What a value can name: the sample's columns, else the strategy's. */
internal fun EditorState.columns(): List<String> =
    reading?.columns?.takeIf { it.isNotEmpty() } ?: draft?.recognise?.let { it.columns + it.optional }.orEmpty()

@Composable
private fun RuleCard(
    index: Int,
    rule: Rule,
    open: Boolean,
    use: RuleUse?,
    problems: List<Problem>,
    textRule: Boolean,
    columns: List<String>,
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
                Words(it.inWords(), style = Theme.type.small, color = if (it.rows == 0) Theme.colours.wrong else Theme.colours.quiet)
            }
        }
        if (open) {
            problems.forEach { Words(it.message, style = Theme.type.small, color = Theme.colours.wrong) }
            TextInput(rule.name.orEmpty(), { replace(rule.copy(name = it.ifBlank { null })) }, "Name")
            Words("If", style = Theme.type.heading)
            ConditionsEditor(rule.conditions, columns) { replace(rule.copy(conditions = it)) }
            Words("Then", style = Theme.type.heading)
            rule.then.slots().forEach { slot -> SlotEditor(slot, columns) { replace(rule.copy(then = it)) } }
            rule.then.otherParts().forEach {
                Words("$it: changed under As text", style = Theme.type.small, color = Theme.colours.quiet)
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

private fun Rule.summary(): String =
    (
        then.slots().filterIsInstance<Slot.Values>().map { "${it.label}: ${it.value.inWords()}" } +
            then.slots().filterIsInstance<Slot.Named>().map { "${it.name}: ${it.value.inWords()}" } +
            then.otherParts()
    ).joinToString("  ·  ")
        .ifEmpty { "Nothing yet" }

private fun RuleUse.inWords(): String =
    when {
        rows == 0 -> "applies to no row"
        alwaysSaidFirst -> "earlier rules always say this first"
        rows == 1 -> "applies to 1 row"
        else -> "applies to $rows rows"
    }

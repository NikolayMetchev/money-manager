package com.moneymanager.ui.screens.strategy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.csvimporter.patternOf
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.Sign
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.strategy.patternProblem
import com.moneymanager.ui.components.PickerButton
import com.moneymanager.ui.components.PickerRow
import com.moneymanager.ui.components.PickerRows
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.TextInput
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.TickBox
import com.moneymanager.ui.components.Words

private enum class Test(
    val title: String,
) {
    IS("is"),
    FITS("fits the pattern"),
    BLANK("is blank"),
    ABOVE("is above zero"),
    BELOW("is below zero"),
}

private val Condition.test: Test
    get() =
        when {
            isAny != null -> Test.IS
            matches != null -> Test.FITS
            sign == Sign.NEGATIVE -> Test.BELOW
            sign == Sign.POSITIVE -> Test.ABOVE
            else -> Test.BLANK
        }

/** The same condition with another test, which keeps only what the new test uses. */
private fun Condition.tested(test: Test): Condition {
    val bare = Condition(value, not = not)
    return when (test) {
        Test.IS -> bare.copy(isAny = listOf(Value.Text("")))
        Test.FITS -> bare.copy(matches = "")
        Test.BLANK -> bare.copy(blank = true)
        Test.ABOVE -> bare.copy(sign = Sign.POSITIVE)
        Test.BELOW -> bare.copy(sign = Sign.NEGATIVE)
    }
}

/** The one control for every "if". All of the conditions have to hold. */
@Composable
internal fun ConditionsEditor(
    conditions: List<Condition>,
    onChange: (List<Condition>) -> Unit,
) {
    conditions.forEachIndexed { index, condition ->
        fun replaced(changed: Condition) = onChange(conditions.mapIndexed { at, old -> if (at == index) changed else old })
        Column(Modifier.fillMaxWidth().padding(start = 12.dp), Arrangement.spacedBy(2.dp)) {
            ValueEditor(if (index == 0) "Value" else "and", condition.value, { replaced(condition.copy(value = it)) })
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                PickerButton(
                    condition.test.title,
                    rows = {
                        PickerRows(
                            Test.entries.map { test ->
                                PickerRow(test.title, marked = test == condition.test) {
                                    if (test != condition.test) replaced(condition.tested(test))
                                }
                            },
                        )
                    },
                )
                TickBox("Not", condition.not, { replaced(condition.copy(not = it)) })
                TextAction(PageAction("Remove condition") { onChange(conditions.filterIndexed { at, _ -> at != index }) })
            }
            condition.matches?.let { pattern ->
                TextInput(pattern, { replaced(condition.copy(matches = it)) }, "Pattern", error = patternProblem(pattern))
                LocalEditing.current.read(condition.value)?.let { text ->
                    MakePattern(text) { span -> replaced(condition.copy(matches = patternOf(text.substring(span)))) }
                }
            }
            condition.isAny?.let { any ->
                any.forEachIndexed { at, value ->
                    ValueEditor(
                        if (at == 0) "Is" else "or",
                        value,
                        { changed -> replaced(condition.copy(isAny = any.mapIndexed { i, old -> if (i == at) changed else old })) },
                        onRemove = { replaced(condition.copy(isAny = any.filterIndexed { i, _ -> i != at })) }.takeIf { any.size > 1 },
                    )
                }
                TextAction(PageAction("Or one more value") { replaced(condition.copy(isAny = any + Value.Text(""))) })
            }
        }
    }
    TextAction(PageAction("Add a condition") { onChange(conditions + Condition(Value.Text(""), isAny = listOf(Value.Text("")))) })
    if (conditions.isNotEmpty()) {
        LocalEditing.current.holds(conditions)?.let { Words(it, style = Theme.type.small, color = Theme.colours.quiet) }
        Words(
            "All of them must hold. For this or that, give a list of values, a pattern, or a second rule.",
            style = Theme.type.small,
            color = Theme.colours.quiet,
        )
    }
}

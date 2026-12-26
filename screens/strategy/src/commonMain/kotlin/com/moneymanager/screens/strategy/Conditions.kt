package com.moneymanager.screens.strategy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.core.strategy.Condition
import com.moneymanager.core.strategy.Sign
import com.moneymanager.core.strategy.Value
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.screens.parts.PickerButton
import com.moneymanager.screens.parts.PickerRow
import com.moneymanager.screens.parts.PickerRows
import com.moneymanager.screens.parts.TextAction
import com.moneymanager.screens.parts.TextInput
import com.moneymanager.screens.parts.TickBox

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
    columns: List<String>,
    onChange: (List<Condition>) -> Unit,
) {
    conditions.forEachIndexed { index, condition ->
        fun replaced(changed: Condition) = onChange(conditions.mapIndexed { at, old -> if (at == index) changed else old })
        Column(Modifier.fillMaxWidth().padding(start = 12.dp), Arrangement.spacedBy(2.dp)) {
            ValueEditor(if (index == 0) "Value" else "and", condition.value, columns, { replaced(condition.copy(value = it)) })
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
            condition.matches?.let { pattern -> TextInput(pattern, { replaced(condition.copy(matches = it)) }, "Pattern") }
            condition.isAny?.let { any ->
                any.forEachIndexed { at, value ->
                    ValueEditor(
                        if (at == 0) "Is" else "or",
                        value,
                        columns,
                        { changed -> replaced(condition.copy(isAny = any.mapIndexed { i, old -> if (i == at) changed else old })) },
                        onRemove = { replaced(condition.copy(isAny = any.filterIndexed { i, _ -> i != at })) }.takeIf { any.size > 1 },
                    )
                }
                TextAction(PageAction("Or one more value") { replaced(condition.copy(isAny = any + Value.Text(""))) })
            }
        }
    }
    TextAction(PageAction("Add a condition") { onChange(conditions + Condition(Value.Text(""), isAny = listOf(Value.Text("")))) })
}

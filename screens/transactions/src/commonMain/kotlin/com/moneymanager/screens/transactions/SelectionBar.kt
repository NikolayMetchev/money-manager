package com.moneymanager.screens.transactions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import com.moneymanager.core.queries.TransactionFilter
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.parts.counted
import com.moneymanager.pages.transactions.Choices
import com.moneymanager.pages.transactions.TransactionPages
import com.moneymanager.screens.frame.PageRead
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.parts.AppDialog
import com.moneymanager.screens.parts.PageHeading
import com.moneymanager.screens.parts.PickerButton
import com.moneymanager.screens.parts.PickerRow
import com.moneymanager.screens.parts.PickerRows
import com.moneymanager.screens.parts.TextAction
import com.moneymanager.screens.parts.TextInput

private enum class ForAll { DETAIL, DIDNT_HAPPEN }

/**
 * In place of the heading while many payments are being chosen: how many are, choosing all that fit, and what can be
 * changed of them together. Each change is saved as one, and leaves the choosing.
 */
@Composable
internal fun PaneScope.SelectionBar(
    pages: TransactionPages,
    filter: TransactionFilter,
    choices: Choices,
    picked: Set<Long>,
    onPick: (Set<Long>?) -> Unit,
) {
    val result by read(pages, filter) { pages.list.all(filter) }
    val fitting = (result as? PageRead.Ready)?.value
    var asked by remember { mutableStateOf<ForAll?>(null) }
    val suggestion by read(pages, picked) { pages.suggestedFor(picked) }
    val title =
        "${counted(picked.size)} selected" + fitting?.let { ", of ${counted(it.size)} that fit" }.orEmpty()
    PageHeading(
        title,
        actions =
            listOfNotNull(
                fitting?.let { all -> PageAction("Select all ${counted(all.size)}") { onPick(all) } },
                PageAction("Done") { onPick(null) },
            ),
    )
    if (picked.isEmpty()) return

    fun done(change: () -> Unit) {
        change()
        onPick(null)
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PickerButton("Give a category", { query ->
            PickerRows(
                choices.categories.matching(query) { it.name }.map { category ->
                    PickerRow(category.name) { done { pages.categoriseAll(picked, category.id) } }
                },
                listOf(PickerRow("No category") { done { pages.categoriseAll(picked, null) } }),
            )
        }, writes = true)
        choices.categories.firstOrNull { it.id == (suggestion as? PageRead.Ready)?.value }?.let { category ->
            TextAction(PageAction("Suggested: ${category.name}", writes = true) { done { pages.categoriseAll(picked, category.id) } })
        }
        TextAction(PageAction("Set a detail", writes = true) { asked = ForAll.DETAIL })
        TextAction(PageAction("They didn't happen", writes = true) { asked = ForAll.DIDNT_HAPPEN })
    }
    when (asked) {
        ForAll.DETAIL -> {
            DetailDialog(choices, onSave = { name, value -> done { pages.detailAll(picked, name, value) } }) { asked = null }
        }

        ForAll.DIDNT_HAPPEN -> {
            DidNotHappenDialog("They didn't happen", onSave = { reason -> done { pages.didNotHappenAll(picked, reason) } }) {
                asked = null
            }
        }

        null -> {}
    }
}

@Composable
private fun DetailDialog(
    choices: Choices,
    onSave: (String, String) -> Unit,
    onDone: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var value by remember { mutableStateOf("") }
    AppDialog(
        "Set a detail",
        onDismiss = onDone,
        buttons = {
            TextAction(PageAction("Cancel", run = onDone))
            TextAction(
                PageAction("Save", enabled = name.isNotBlank() && value.isNotBlank(), writes = true) {
                    onSave(name, value)
                    onDone()
                },
            )
        },
    ) {
        TextInput(name, { name = it }, "Detail")
        // The names already in use, so that one detail isn't spelt two ways.
        choices.details
            .filter { it != name && it.contains(name.trim(), ignoreCase = true) }
            .take(SUGGESTED)
            .forEach { TextAction(PageAction(it) { name = it }) }
        TextInput(value, { value = it }, "Value")
    }
}

private const val SUGGESTED = 4

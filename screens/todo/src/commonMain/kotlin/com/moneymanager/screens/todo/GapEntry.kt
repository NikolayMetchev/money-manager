package com.moneymanager.screens.todo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.pages.frame.TransactionRef
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.todo.GapForm
import com.moneymanager.pages.todo.Pick
import com.moneymanager.pages.todo.ToDoPages
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.parts.AmountInput
import com.moneymanager.screens.parts.Asking
import com.moneymanager.screens.parts.ListRow
import com.moneymanager.screens.parts.Picker
import com.moneymanager.screens.parts.PickerRow
import com.moneymanager.screens.parts.PickerRows
import com.moneymanager.screens.parts.PrimaryButton
import com.moneymanager.screens.parts.TextAction

/** What was typed into the form of a gap. */
internal class GapEntry(
    private val form: GapForm,
) {
    private val typed = mutableStateMapOf<Long, String>()
    private var account by mutableStateOf<Pick?>(null)
    private var asset by mutableStateOf<Pick?>(null)

    @Composable
    fun Content(
        scope: PaneScope,
        pages: ToDoPages,
        asking: Asking,
        next: () -> Unit,
    ) {
        val shown = form.lines.map { it.transaction }
        Column(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
            val symbol =
                asset?.name ?: form.assets
                    .firstOrNull { it.id == form.sentAsset }
                    ?.name
                    .orEmpty()
            for (line in form.lines) {
                val open: (() -> Unit)? = line.transaction?.let { { scope.open(TransactionRef(it)) } }
                ListRow(line.date, about = "Sent", amounts = listOf(line.sent), onClick = open)
                AmountInput(typed[line.record].orEmpty(), { typed[line.record] = it }, symbol, label = "The ${form.name.lowercase()}")
                line.suggestion?.let { suggestion ->
                    TextAction(
                        PageAction(suggestion.label, !asking.busy) {
                            asking.ask(onSaved = next) { pages.answer(suggestion, shown) }
                        },
                    )
                }
            }
            if (!form.part) AssetPicker()
            AccountPicker()
            val answer = pages.typedAnswer(form, typed, account?.id, asset?.id)
            Row(Modifier.padding(top = 6.dp), Arrangement.spacedBy(16.dp)) {
                PrimaryButton(
                    PageAction(
                        if (answer == null) "Save" else "Save ${answer.decisions.size}",
                        answer != null && !asking.busy,
                    ) {
                        val filled = answer ?: return@PageAction
                        asking.ask(onSaved = next) { pages.answer(filled, shown) }
                    },
                )
                TextAction(
                    PageAction("None had one", !asking.busy) {
                        asking.ask(onSaved = next) { pages.answer(pages.nothingMissing(form), shown) }
                    },
                )
            }
        }
    }

    @Composable
    private fun AssetPicker() {
        Picker(
            "Asset",
            asset?.name.orEmpty(),
            { query ->
                PickerRows(
                    form.assets
                        .filter { it.id != form.sentAsset && it.name.contains(query, ignoreCase = true) }
                        .map { pick -> PickerRow(pick.name) { asset = pick } },
                )
            },
        )
    }

    @Composable
    private fun AccountPicker() {
        val none = if (form.part) "The fee account" else "The same account"
        Picker(
            if (form.part) "It goes to" else "Received by",
            account?.name ?: none,
            { query ->
                PickerRows(
                    form.accounts.filter { it.name.contains(query, ignoreCase = true) }.map { pick ->
                        PickerRow(pick.name) { account = pick }
                    },
                    listOf(PickerRow(none) { account = null }),
                )
            },
        )
    }
}

@Composable
internal fun rememberGapEntry(form: GapForm): GapEntry = remember(form) { GapEntry(form) }

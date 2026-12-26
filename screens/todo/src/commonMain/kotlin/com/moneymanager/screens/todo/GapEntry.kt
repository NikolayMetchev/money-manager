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
import com.moneymanager.core.engine.QuestionRef
import com.moneymanager.pages.frame.TransactionRef
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.todo.Answer
import com.moneymanager.pages.todo.GapDraft
import com.moneymanager.pages.todo.GapForm
import com.moneymanager.pages.todo.ToDoPages
import com.moneymanager.pages.todo.ToDoSaves
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.parts.AmountInput
import com.moneymanager.screens.parts.ListRow
import com.moneymanager.screens.parts.Picker
import com.moneymanager.screens.parts.PickerRow
import com.moneymanager.screens.parts.PickerRows
import com.moneymanager.screens.parts.PrimaryButton
import com.moneymanager.screens.parts.TextAction

/** How many lines of a form are shown at first, and how many more each time. */
private const val LINES = 50

/** What was typed into the form of a gap. It is kept, so a form that couldn't be saved comes back as it was. */
internal class GapEntry(
    private val saves: ToDoSaves,
    private val ref: QuestionRef,
    private val form: GapForm,
) {
    private val typed = mutableStateMapOf<Long, String>().apply { saves.draft(ref)?.let { putAll(it.amounts) } }
    private var account by mutableStateOf(saves.draft(ref).let { if (it == null) form.last else it.account })
    private var asset by mutableStateOf(saves.draft(ref)?.asset)
    private var shownLines by mutableStateOf(LINES)

    private fun keep() = saves.keep(ref, GapDraft(typed.toMap(), account, asset))

    @Composable
    fun Content(
        scope: PaneScope,
        pages: ToDoPages,
        save: (Answer, List<Long?>) -> Unit,
    ) {
        val shown = form.lines.map { it.transaction }
        Column(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
            val symbol =
                asset?.name ?: form.assets
                    .firstOrNull { it.id == form.sentAsset }
                    ?.name
                    .orEmpty()
            for (line in form.lines.take(shownLines)) {
                val open: (() -> Unit)? = line.transaction?.let { { scope.open(TransactionRef(it)) } }
                ListRow(line.date, about = "Sent", amounts = listOf(line.sent), onClick = open)
                AmountInput(
                    typed[line.record].orEmpty(),
                    {
                        typed[line.record] = it
                        keep()
                    },
                    symbol,
                    label = "The ${form.name.lowercase()}",
                )
                line.suggestion?.let { suggestion ->
                    TextAction(PageAction(suggestion.label, writes = true) { save(suggestion, shown) })
                }
            }
            if (form.lines.size > shownLines) {
                TextAction(PageAction("Show more of ${form.lines.size - shownLines}") { shownLines += LINES })
            }
            if (!form.part) AssetPicker()
            AccountPicker()
            val answer = pages.typedAnswer(form, typed, account?.id, asset?.id)
            Row(Modifier.padding(top = 6.dp), Arrangement.spacedBy(16.dp)) {
                PrimaryButton(
                    PageAction(
                        if (answer == null) "Save" else "Save ${answer.decisions.size}",
                        answer != null,
                        writes = true,
                    ) {
                        answer?.let { save(it, shown) }
                    },
                )
                TextAction(PageAction("None had one", writes = true) { save(pages.nothingMissing(form), shown) })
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
                        .map { pick ->
                            PickerRow(pick.name) {
                                asset = pick
                                keep()
                            }
                        },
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
                        PickerRow(pick.name) {
                            account = pick
                            keep()
                        }
                    },
                    listOf(
                        PickerRow(none) {
                            account = null
                            keep()
                        },
                    ),
                )
            },
        )
    }
}

@Composable
internal fun rememberGapEntry(
    saves: ToDoSaves,
    ref: QuestionRef,
    form: GapForm,
): GapEntry = remember(ref, form) { GapEntry(saves, ref, form) }

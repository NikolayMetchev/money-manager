package com.moneymanager.screens.checks

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.moneymanager.pages.checks.ChecksPages
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.frame.ReadContent
import com.moneymanager.screens.parts.AppDialog
import com.moneymanager.screens.parts.PickerButton
import com.moneymanager.screens.parts.PrimaryButton
import com.moneymanager.screens.parts.Remark
import com.moneymanager.screens.parts.TextAction
import com.moneymanager.screens.parts.Words

/**
 * What is asked before many of theirs are counted: where the other side went, once for each account that isn't linked,
 * and which of them can't be counted. [onCount] is given the account of each line.
 */
@Composable
internal fun PaneScope.CountDialog(
    pages: ChecksPages,
    comparison: String,
    records: List<Long>,
    onDismiss: () -> Unit,
    onCount: (List<Long>, Map<Long, Long>) -> Unit,
) {
    val result by read(pages, comparison, records) { pages.countPlan(comparison, people, records) }
    var chosen by remember(records) { mutableStateOf(emptyMap<String, Long>()) }
    ReadContent(result) { plan ->
        val ready = plan.countable.isNotEmpty() && plan.unlinked.all { it.theirs in chosen }
        val count = plan.countable.size
        AppDialog(
            "Count what only they have",
            onDismiss,
            buttons = {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextAction(PageAction("Cancel", run = onDismiss))
                    Column(Modifier.weight(1f)) {}
                    PrimaryButton(
                        PageAction("Count $count", ready, writes = true) {
                            val accounts =
                                plan.unlinked
                                    .flatMap { name -> name.lines.map { it to chosen.getValue(name.theirs) } }
                                    .toMap()
                            onCount(plan.countable, accounts)
                        },
                    )
                }
            },
        ) {
            if (plan.cannot.isNotEmpty()) {
                Words("These can't be counted:")
                plan.cannot.forEach { Remark(it) }
            }
            plan.unlinked.forEach { name ->
                Words("Where did the other side go? ${name.theirs}, ${if (name.lines.size == 1) "once" else "${name.lines.size} times"}")
                PickerButton(
                    plan.accounts.firstOrNull { it.id == chosen[name.theirs] }?.name ?: "Choose an account",
                    { query -> picks(query, plan.accounts) { chosen = chosen + (name.theirs to it) } },
                )
            }
            if (plan.cannot.isEmpty() && plan.unlinked.isEmpty()) Words("What it changes is shown before it is saved.")
        }
    }
}

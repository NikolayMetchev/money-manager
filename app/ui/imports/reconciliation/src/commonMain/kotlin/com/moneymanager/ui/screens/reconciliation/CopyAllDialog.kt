package com.moneymanager.ui.screens.reconciliation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.domain.model.AccountId
import com.moneymanager.reconciliation.BulkCopyPlan
import com.moneymanager.reconciliation.CopyPlan

/**
 * Confirms "Copy all to Money Manager": how many of [sourceName]'s rows [plan] books on the linked accounts, and why
 * the rest can't be copied (a wallet linked to no account, or to several). Rows to or from an account no link decides
 * (the source's "External") wait for a person to choose where they go ([CopyAccountChooser]); [needs] lists them with
 * their rows, chosen or not, and [chosen] holds the choices.
 */
@Composable
internal fun CopyAllDialog(
    sourceName: String,
    plan: BulkCopyPlan,
    needs: Map<CopyPlan.NeedsAccount, Int>,
    chosen: Map<AccountId, AccountId>,
    choices: CopyAccountChoices,
    onChoose: (shadow: AccountId, account: AccountId) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val count = plan.copies.size
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Copy to Money Manager") },
        text = {
            // Scrolls when there are many accounts to choose for, or many reasons rows can't be copied.
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    if (count == 0) {
                        if (plan.needsAccount.isEmpty()) {
                            "None of these $sourceName rows can be copied."
                        } else {
                            "Choose where these $sourceName rows go."
                        }
                    } else {
                        "Book $count $sourceName ${if (count == 1) "row" else "rows"} on the linked Money Manager accounts and " +
                            "match each to its row. Re-importing $sourceName updates or removes the copies."
                    },
                )
                needs.entries.sortedByDescending { it.value }.forEach { [need, rows] ->
                    CopyAccountChooser(need, chosen[need.shadow], choices, onChosen = { onChoose(need.shadow, it) }, rows = rows)
                }
                if (plan.blocked.isNotEmpty()) {
                    Text("${plan.blockedCount} can't be copied:", style = MaterialTheme.typography.titleSmall)
                    plan.blocked.entries.sortedByDescending { it.value }.forEach { [reason, rows] ->
                        Text("• $reason ($rows)", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = count > 0) { Text(if (count == 0) "Copy" else "Copy $count") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

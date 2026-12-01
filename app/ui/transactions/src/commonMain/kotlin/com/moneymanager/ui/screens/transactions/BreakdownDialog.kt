package com.moneymanager.ui.screens.transactions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.bigdecimal.BigInteger
import com.moneymanager.domain.model.Asset
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.Transfer
import com.moneymanager.importengineapi.BreakdownItemInput
import com.moneymanager.ui.util.formatAmount
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** One editable item: its label and amount as typed. */
private class ItemDraft(
    label: String,
    amount: String,
) {
    var label by mutableStateOf(label)
    var amount by mutableStateOf(amount)

    fun parsed(asset: Asset): BreakdownItemInput? {
        val money = amountOf(amount, asset)?.takeIf { it.isPositive() } ?: return null
        return label.trim().takeIf { it.isNotEmpty() }?.let { BreakdownItemInput(it, money) }
    }
}

/** [text] as an amount of [asset], or null when it isn't a number the asset can hold exactly. */
private fun amountOf(
    text: String,
    asset: Asset,
): Money? =
    runCatching { Money.fromDisplayValue(BigDecimal(text.trim().replace(",", "")), asset) }
        .getOrNull()

/**
 * Breaks [whole] down by hand into the items it is made of (a grocery bill into its receipt's lines), starting from
 * [existing], its current hand-made items. The running total is shown against the whole, and the remainder can be
 * added as an item of its own; items that don't add up are warned about but can still be saved, as a receipt may
 * leave something out. Saving with no items removes the breakdown.
 */
@Composable
internal fun BreakdownDialog(
    whole: Transfer,
    existing: List<Transfer>,
    onDismiss: () -> Unit,
    onSave: suspend (List<BreakdownItemInput>) -> Unit,
) {
    val asset = whole.amount.asset
    val items =
        remember {
            mutableStateListOf<ItemDraft>().apply {
                existing.forEach { add(ItemDraft(it.description, it.amount.toDisplayValue().toString())) }
                if (isEmpty()) add(ItemDraft("", ""))
            }
        }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val parsed = items.map { it.parsed(asset) }
    val valid = parsed.all { it != null }
    val total = parsed.filterNotNull().fold(Money.zero(asset)) { sum, item -> sum + item.amount }
    val remainder = whole.amount - total

    fun save(toSave: List<BreakdownItemInput>) {
        saving = true
        scope.launch {
            try {
                onSave(toSave)
            } catch (expected: Exception) {
                if (expected is CancellationException) throw expected
                error = expected.message ?: "Couldn't save the breakdown"
                saving = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Break down ${whole.description.ifBlank { "this transaction" }}")
                if (saving) LinearProgressIndicator(modifier = Modifier.fillMaxWidth().testTag("breakdown-saving"))
            }
        },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "List what ${formatAmount(whole.amount)} paid for. The items show under the transaction but are " +
                        "excluded from balances, as the transaction already counts them.",
                    style = MaterialTheme.typography.bodySmall,
                )
                items.forEachIndexed { index, item ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = item.label,
                            onValueChange = { item.label = it },
                            label = { Text("Item") },
                            singleLine = true,
                            isError = item.label.isBlank(),
                            modifier = Modifier.weight(2f).testTag("breakdown-item-label"),
                        )
                        OutlinedTextField(
                            value = item.amount,
                            onValueChange = { item.amount = it },
                            label = { Text("Amount") },
                            singleLine = true,
                            isError = amountOf(item.amount, asset)?.isPositive() != true,
                            modifier = Modifier.weight(1f).testTag("breakdown-item-amount"),
                        )
                        TextButton(onClick = { items.removeAt(index) }, modifier = Modifier.testTag("breakdown-item-remove")) {
                            Text("Remove")
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { items.add(ItemDraft("", "")) }, modifier = Modifier.testTag("breakdown-add")) {
                        Text("Add item")
                    }
                    if (remainder.isPositive()) {
                        TextButton(
                            onClick = { items.add(ItemDraft("Other", remainder.toDisplayValue().toString())) },
                            modifier = Modifier.testTag("breakdown-add-remainder"),
                        ) { Text("Add remainder") }
                    }
                }
                Text(
                    "Items ${formatAmount(total)} of ${formatAmount(whole.amount)}",
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.testTag("breakdown-total"),
                )
                if (remainder.amount != BigInteger.ZERO && items.isNotEmpty()) {
                    Text(
                        if (remainder.isPositive()) {
                            "${formatAmount(remainder)} is not accounted for."
                        } else {
                            "The items come to ${formatAmount(-remainder)} more than the transaction."
                        },
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("breakdown-mismatch"),
                    )
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid && items.isNotEmpty() && !saving,
                onClick = { save(parsed.filterNotNull()) },
                modifier = Modifier.testTag("breakdown-save"),
            ) { Text("Save breakdown") }
        },
        dismissButton = {
            Row {
                if (existing.isNotEmpty()) {
                    TextButton(
                        onClick = { save(emptyList()) },
                        enabled = !saving,
                        modifier = Modifier.testTag("breakdown-remove"),
                    ) { Text("Remove breakdown") }
                }
                TextButton(onClick = onDismiss, enabled = !saving) { Text("Cancel") }
            }
        },
    )
}

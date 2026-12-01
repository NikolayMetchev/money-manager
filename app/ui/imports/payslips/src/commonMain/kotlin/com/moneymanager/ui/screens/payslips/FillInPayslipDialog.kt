package com.moneymanager.ui.screens.payslips

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.builtin.UkPayslipStrategies
import com.moneymanager.builtin.UkPayslipStrategies.ManualItem
import com.moneymanager.builtin.UkPayslipStrategies.ManualPayslip
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate

/** One editable line: its label and amount as typed. */
private class ItemDraft(
    label: String,
    amount: String,
) {
    var label by mutableStateOf(label)
    var amount by mutableStateOf(amount)

    fun parsed(): ManualItem? =
        amountOf(amount)?.let { ManualItem(label.trim(), it) }?.takeIf { UkPayslipStrategies.readableLabel(it.label) }
}

// Up to two decimal places, as a payslip prints them; a minus for a line going the other way.
private val AMOUNT = Regex("""^-?\d+(\.\d{1,2})?$""")

private fun amountOf(text: String): BigDecimal? =
    text
        .trim()
        .replace(",", "")
        .takeIf { AMOUNT.matches(it) }
        ?.let { BigDecimal(it) }

/**
 * Fills in a missing payslip, starting from [draft] (the payslip before it, at the missing period's pay day): its pay
 * day and every earning and deduction can be changed, added or removed. Saving books it as UK Payslips books a PDF.
 */
@Composable
internal fun FillInPayslipDialog(
    draft: ManualPayslip,
    onDismiss: () -> Unit,
    onSave: suspend (ManualPayslip) -> Unit,
) {
    var payDate by remember { mutableStateOf(draft.payDate.toString()) }
    val earnings = remember { draft.earnings.map { ItemDraft(it.label, UkPayslipStrategies.money(it.amount)) }.toMutableStateList() }
    val deductions = remember { draft.deductions.map { ItemDraft(it.label, UkPayslipStrategies.money(it.amount)) }.toMutableStateList() }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val date = runCatching { LocalDate.parse(payDate.trim()) }.getOrNull()
    val parsedEarnings = earnings.map { it.parsed() }
    val parsedDeductions = deductions.map { it.parsed() }
    val payslip =
        if (date != null && parsedEarnings.all { it != null } && parsedDeductions.all { it != null } && earnings.isNotEmpty()) {
            draft.copy(payDate = date, earnings = parsedEarnings.filterNotNull(), deductions = parsedDeductions.filterNotNull())
        } else {
            null
        }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("Fill in ${draft.periodKind} ${draft.periodNumber} for ${draft.employer}") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "Started from the payslip before it. Check every amount against what was paid; the net pay is matched " +
                        "to the bank's record of the salary.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = payDate,
                    onValueChange = { payDate = it },
                    label = { Text("Pay day (YYYY-MM-DD)") },
                    isError = date == null,
                    singleLine = true,
                    modifier = Modifier.testTag("payslip-pay-day"),
                )
                ItemList("Earnings", earnings, "payslip-earning")
                ItemList("Deductions", deductions, "payslip-deduction")
                payslip?.let {
                    Text(
                        "Gross ${UkPayslipStrategies.money(it.gross)} · Net ${UkPayslipStrategies.money(it.net)}",
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.testTag("payslip-totals"),
                    )
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = payslip != null && !saving,
                onClick = {
                    val toSave = payslip ?: return@TextButton
                    saving = true
                    scope.launch {
                        try {
                            onSave(toSave)
                        } catch (expected: Exception) {
                            if (expected is CancellationException) throw expected
                            error = expected.message ?: "Couldn't save the payslip"
                            saving = false
                        }
                    }
                },
                modifier = Modifier.testTag("payslip-save"),
            ) { Text("Save payslip") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !saving) { Text("Cancel") } },
    )
}

private fun <T> List<T>.toMutableStateList(): SnapshotStateList<T> = mutableStateListOf<T>().also { it.addAll(this) }

@Composable
private fun ItemList(
    title: String,
    items: SnapshotStateList<ItemDraft>,
    tag: String,
) {
    Text(title, fontWeight = FontWeight.Bold)
    items.forEachIndexed { index, item ->
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = item.label,
                onValueChange = { item.label = it },
                singleLine = true,
                isError = !UkPayslipStrategies.readableLabel(item.label.trim()),
                supportingText =
                    if (UkPayslipStrategies.readableLabel(item.label.trim())) null else ({ Text("Start with a letter; no double spaces") }),
                modifier = Modifier.weight(2f).testTag("$tag-label"),
            )
            OutlinedTextField(
                value = item.amount,
                onValueChange = { item.amount = it },
                singleLine = true,
                isError = amountOf(item.amount) == null,
                modifier = Modifier.weight(1f).testTag("$tag-amount"),
            )
            TextButton(onClick = { items.removeAt(index) }) { Text("Remove") }
        }
    }
    TextButton(onClick = { items.add(ItemDraft("", "0.00")) }, modifier = Modifier.padding(start = 0.dp).testTag("$tag-add")) {
        Text("Add ${title.lowercase().removeSuffix("s")}")
    }
}

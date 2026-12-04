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
import com.moneymanager.domain.model.Money
import com.moneymanager.ui.util.formatAmount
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

internal fun amountOf(text: String): BigDecimal? =
    text
        .trim()
        .replace(",", "")
        .takeIf { AMOUNT.matches(it) }
        ?.let { BigDecimal(it) }

/**
 * Fills in a missing payslip, starting from [draft] (the nearest payslip, at the missing pay day): its pay day, tax
 * period and every earning and deduction can be changed, added or removed. [paid] is what the bank received, when it
 * is filled in for a salary payment, and [editing] says it replaces an imported payslip. Saving books it as UK Payslips books a PDF.
 */
@Composable
internal fun FillInPayslipDialog(
    draft: ManualPayslip,
    paid: Money?,
    editing: Boolean,
    onDismiss: () -> Unit,
    onSave: suspend (ManualPayslip) -> Unit,
) {
    var payDate by remember { mutableStateOf(draft.payDate.toString()) }
    var periodNumber by remember { mutableStateOf(draft.periodNumber.toString()) }
    val earnings = remember { draft.earnings.map { ItemDraft(it.label, UkPayslipStrategies.money(it.amount)) }.toMutableStateList() }
    val deductions = remember { draft.deductions.map { ItemDraft(it.label, UkPayslipStrategies.money(it.amount)) }.toMutableStateList() }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val date = runCatching { LocalDate.parse(payDate.trim()) }.getOrNull()
    val period = periodNumber.trim().toIntOrNull()?.takeIf { it > 0 }
    val parsedEarnings = earnings.map { it.parsed() }
    val parsedDeductions = deductions.map { it.parsed() }
    val validEntries = earnings.isNotEmpty() && parsedEarnings.all { it != null } && parsedDeductions.all { it != null }
    val payslip =
        if (date != null && period != null && validEntries) {
            draft.copy(
                payDate = date,
                periodNumber = period,
                earnings = parsedEarnings.filterNotNull(),
                deductions = parsedDeductions.filterNotNull(),
            )
        } else {
            null
        }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text((if (editing) "Edit a payslip for " else "Fill in a payslip for ") + draft.employer)
                if (saving) {
                    Text(
                        if (editing) {
                            "Saving: unimporting the old payslip, importing this one and matching it to the bank's records…"
                        } else {
                            "Saving: importing the payslip and matching it to the bank's records…"
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().testTag("payslip-saving"))
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    (
                        if (editing) {
                            "Saving unimports its file (left ignored) and books this instead. "
                        } else {
                            "Started from the nearest payslip. "
                        }
                    ) +
                        "Check every amount against what was paid; the net pay is matched " +
                        "to the bank's record of the salary.",
                    style = MaterialTheme.typography.bodySmall,
                )
                paid?.let {
                    Text(
                        "The bank received ${formatAmount(it)}.",
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.testTag("payslip-paid"),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = payDate,
                        onValueChange = { payDate = it },
                        label = { Text("Pay day (YYYY-MM-DD)") },
                        isError = date == null,
                        singleLine = true,
                        modifier = Modifier.weight(2f).testTag("payslip-pay-day"),
                    )
                    OutlinedTextField(
                        value = periodNumber,
                        onValueChange = { periodNumber = it },
                        label = { Text("Tax ${draft.periodKind.lowercase()}") },
                        isError = period == null,
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("payslip-period"),
                    )
                }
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

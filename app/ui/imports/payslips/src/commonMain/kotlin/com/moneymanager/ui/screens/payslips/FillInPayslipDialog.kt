package com.moneymanager.ui.screens.payslips

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.moneymanager.builtin.UkPayslipStrategies.ManualPayslip
import com.moneymanager.domain.model.Money
import com.moneymanager.ui.util.formatAmount
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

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
    val form = remember { PayslipFormState(draft) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val payslip = form.toPayslip()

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
                PayslipForm(form, editableEmployment = false)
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

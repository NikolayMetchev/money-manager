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
import androidx.compose.ui.unit.dp
import com.moneymanager.builtin.UkP60Strategies.ManualP60
import com.moneymanager.domain.model.Money
import com.moneymanager.reconciliation.P60Figure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Fills in or edits a P60, starting from [draft]. [payslips] is what the tax year's payslips add up to, shown under the
 * figure it should equal. [editing] says it replaces an imported P60. Saving books it as UK P60 books a PDF.
 */
@Composable
internal fun FillInP60Dialog(
    draft: ManualP60,
    payslips: Map<P60Figure, Money>,
    editing: Boolean,
    onDismiss: () -> Unit,
    onSave: suspend (ManualP60) -> Unit,
) {
    val form = remember { P60FormState(draft) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val p60 = form.toP60()

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text((if (editing) "Edit the P60 for " else "Fill in a P60 for ") + draft.employer)
                if (saving) {
                    Text(
                        if (editing) "Saving: unimporting the old P60 and importing this one…" else "Saving: importing the P60…",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().testTag("p60-saving"))
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    (if (editing) "Saving unimports its file (left ignored) and books this instead. " else "Started from the payslips. ") +
                        "Check every figure against the certificate; zero loans print nothing.",
                    style = MaterialTheme.typography.bodySmall,
                )
                P60Form(form, payslips, draft.taxYear, enabled = !saving, editableEmployment = false)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = p60 != null && !saving,
                onClick = {
                    val toSave = p60 ?: return@TextButton
                    saving = true
                    scope.launch {
                        try {
                            onSave(toSave)
                        } catch (expected: Exception) {
                            if (expected is CancellationException) throw expected
                            error = expected.message ?: "Couldn't save the P60"
                            saving = false
                        }
                    }
                },
                modifier = Modifier.testTag("p60-save"),
            ) { Text("Save P60") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !saving) { Text("Cancel") } },
    )
}

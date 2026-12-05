package com.moneymanager.ui.screens.payslips

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.csv.PdfImportSource
import com.moneymanager.domain.repository.CsvImportReadRepository
import com.moneymanager.domain.repository.TransactionReadRepository
import com.moneymanager.reconciliation.EmploymentP60s
import com.moneymanager.reconciliation.EmploymentPayslips
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

private class Loaded(
    val fileName: String,
    val pdf: PdfImportSource,
    val payslips: List<EmploymentPayslips>,
    val p60s: List<EmploymentP60s>,
)

/**
 * The manual entry for the PDF import [importId]: the PDF beside a payslip or P60 form, started from what the file's
 * text says and the payslips and P60s around its date. [record] gets the typed lines to put against the file (it
 * replaces the file's lines, imports it and marks it entered by hand) and [onSaved] runs once it has. When the entry is
 * an edit of an imported document, [initial] is that document and starts the form as it is.
 */
@Composable
fun PdfManualEntry(
    importId: CsvImportId,
    csvImportRepository: CsvImportReadRepository,
    transactionRepository: TransactionReadRepository,
    initial: ManualEntryInitial? = null,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
    record: suspend (List<String>) -> Unit,
) {
    var loaded by remember(importId) { mutableStateOf<Loaded?>(null) }
    var failure by remember(importId) { mutableStateOf<String?>(null) }
    LaunchedEffect(importId) {
        try {
            val file = checkNotNull(csvImportRepository.getImport(importId).first()) { "This file is gone" }
            val pdf = checkNotNull(csvImportRepository.getPdfSource(importId)) { "This isn't a PDF import" }
            loaded =
                Loaded(
                    file.originalFileName,
                    pdf,
                    payslipPlan(transactionRepository).first(),
                    p60Plan(transactionRepository).first(),
                )
        } catch (expected: IllegalStateException) {
            if (expected is CancellationException) throw expected
            failure = expected.message
        }
    }
    val ready = loaded
    if (ready == null) {
        failure?.let { message ->
            AlertDialog(
                onDismissRequest = onDismiss,
                text = { Text(message) },
                confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } },
            )
        }
        return
    }
    val start =
        remember(ready) {
            val hints = documentHints(ready.pdf.lines, (ready.payslips.map { it.employment } + ready.p60s.map { it.employment }).distinct())
            manualEntryStart(hints, ready.payslips, ready.p60s).withInitial(initial)
        }
    ManualEntryDialog(
        fileName = ready.fileName,
        pdfBytes = ready.pdf.fileBytes,
        start = start,
        payslips = ready.payslips,
        p60s = ready.p60s,
        onDismiss = onDismiss,
        save = { lines ->
            record(lines)
            onSaved()
        },
    )
}

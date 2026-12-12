package com.moneymanager.ui.screens.payslips

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.moneymanager.builtin.UkP60Strategies
import com.moneymanager.builtin.UkP60Strategies.ManualP60
import com.moneymanager.builtin.UkPayslipStrategies
import com.moneymanager.builtin.UkPayslipStrategies.ManualPayslip
import com.moneymanager.domain.model.Money
import com.moneymanager.reconciliation.EmploymentP60s
import com.moneymanager.reconciliation.EmploymentPayslips
import com.moneymanager.reconciliation.taxYearOf
import com.moneymanager.ui.components.pdf.PdfViewer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** What the manual entry starts from: the document's kind and a draft of each, from what its text and the neighbours say. */
internal class ManualEntryStart(
    val kind: DocumentKind,
    val payslip: ManualPayslip,
    val p60: ManualP60,
    val employment: String?,
    val paid: Money? = null,
    // The payslip being edited as it is saved, so the form highlights what differs from it.
    val savedPayslip: ManualPayslip? = null,
)

private val SIDE_BY_SIDE_MIN_WIDTH = 900.dp

/** The start of a manual entry for a PDF with [hints], over the plans of the payslips and P60s already imported. */
internal fun manualEntryStart(
    hints: DocumentHints,
    payslips: List<EmploymentPayslips>,
    p60s: List<EmploymentP60s>,
): ManualEntryStart {
    val known = (payslips.map { it.employment } + p60s.map { it.employment }).distinct()
    val employment = hints.employment ?: known.singleOrNull()
    val kind = hints.kind ?: DocumentKind.PAYSLIP
    val payslip = employment?.let { payslipPrefill(payslips, it, hints.payDate) } ?: blankPayslip(employment, hints.payDate)
    val taxYear = hints.taxYear ?: hints.payDate?.let { taxYearOf(it) }
    val p60 = employment?.let { e -> taxYear?.let { p60Prefill(p60s, e, it) } } ?: blankP60(employment, taxYear)
    return ManualEntryStart(kind, payslip, p60, employment)
}

/**
 * A PDF beside the form a person types its payslip or P60 into: the PDF on the left, the form on the right (stacked on a
 * narrow window). The form starts from [start]; "Prefill" starts it again from the payslips or P60s of the employment
 * and date typed in it. [save] gets the lines the form's document is read from.
 */
@Composable
internal fun ManualEntryDialog(
    fileName: String,
    pdfBytes: ByteArray,
    start: ManualEntryStart,
    payslips: List<EmploymentPayslips>,
    p60s: List<EmploymentP60s>,
    onDismiss: () -> Unit,
    save: suspend (List<String>) -> Unit,
) {
    var kind by remember { mutableStateOf(start.kind) }
    val payslipForm = remember { PayslipFormState(start.payslip, start.savedPayslip) }
    val p60Form = remember { P60FormState(start.p60) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val employments = remember(payslips, p60s) { (payslips.map { it.employment } + p60s.map { it.employment }).distinct() }

    val payslip = payslipForm.toPayslip()
    val p60 = p60Form.toP60()
    val texts =
        when (kind) {
            DocumentKind.PAYSLIP -> payslip?.let { UkPayslipStrategies.manualPayslipLines(it) }
            DocumentKind.P60 -> p60?.let { UkP60Strategies.manualP60Lines(it) }
        }
    val p60Sums =
        remember(p60s, p60Form.employer, p60Form.employeeNumber, p60Form.year) {
            val employment = "${p60Form.employer} #${p60Form.employeeNumber.trim()}"
            p60s
                .firstOrNull { it.employment == employment }
                ?.years
                ?.firstOrNull { it.taxYear == p60Form.year }
                ?.figures
                ?.mapNotNull { check -> check.payslips?.let { check.figure to it } }
                ?.toMap()
                .orEmpty()
        }

    fun prefill(employment: String?) {
        notice = null
        val chosen = employment ?: "${currentEmployer(kind, payslipForm, p60Form)} #${currentNumber(kind, payslipForm, p60Form)}"
        when (kind) {
            DocumentKind.PAYSLIP -> {
                val found = payslipPrefill(payslips, chosen, payslipForm.date)
                if (found == null) notice = "No payslips of $chosen to start from." else payslipForm.apply(found)
            }

            DocumentKind.P60 -> {
                val year = p60Form.year ?: taxYearOf(payslipForm.date)
                val found = p60Prefill(p60s, chosen, year)
                if (found == null) notice = "No payslips or P60s of $chosen for that tax year to start from." else p60Form.apply(found)
            }
        }
    }

    Dialog(
        onDismissRequest = { if (!saving) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.96f).fillMaxHeight(0.94f).testTag("manual-entry"),
            shape = MaterialTheme.shapes.large,
            tonalElevation = 6.dp,
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val sideBySide = maxWidth >= SIDE_BY_SIDE_MIN_WIDTH
                val pdf: @Composable (Modifier) -> Unit = { modifier ->
                    Column(modifier = modifier.padding(12.dp)) {
                        Text(fileName, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        PdfViewer(bytes = pdfBytes, modifier = Modifier.weight(1f).fillMaxWidth())
                    }
                }
                val entry: @Composable (Modifier) -> Unit = { modifier ->
                    Column(modifier = modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Enter it by hand", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Type what the document says. Saving replaces the text read from the file with this, imports " +
                                "it and records it as entered by hand; the PDF stays attached.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (saving) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().testTag("manual-entry-saving"))
                        }
                        Column(
                            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                DocumentKind.entries.forEach { option ->
                                    FilterChip(
                                        selected = kind == option,
                                        onClick = { kind = option },
                                        enabled = !saving,
                                        label = { Text(if (option == DocumentKind.PAYSLIP) "Payslip" else "P60") },
                                        modifier = Modifier.testTag("manual-entry-kind-${option.name.lowercase()}"),
                                    )
                                }
                            }
                            EmploymentPrefill(employments, enabled = !saving, onPick = ::prefill, onPrefill = { prefill(null) })
                            notice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                            when (kind) {
                                DocumentKind.PAYSLIP -> {
                                    PayslipForm(
                                        payslipForm,
                                        editableEmployment = true,
                                        enabled = !saving,
                                        // Only while it is still that payslip's employment and day: a prefill for another is
                                        // another payslip, which that payment never paid.
                                        paid =
                                            start.paid
                                                ?.takeIf {
                                                    payslipForm.date == start.payslip.payDate &&
                                                        payslipForm.employer.trim() == start.payslip.employer &&
                                                        payslipForm.employeeNumber.trim() == start.payslip.employeeNumber
                                                }?.toDisplayValue(),
                                    )
                                }

                                DocumentKind.P60 -> {
                                    P60Form(
                                        p60Form,
                                        p60Sums,
                                        p60Form.year ?: 0,
                                        enabled = !saving,
                                        editableEmployment = true,
                                    )
                                }
                            }
                            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), modifier = Modifier.fillMaxWidth()) {
                            TextButton(onClick = onDismiss, enabled = !saving) { Text("Cancel") }
                            TextButton(
                                enabled = texts != null && !saving,
                                onClick = {
                                    val lines = texts ?: return@TextButton
                                    saving = true
                                    error = null
                                    scope.launch {
                                        try {
                                            save(lines)
                                        } catch (expected: Exception) {
                                            if (expected is CancellationException) throw expected
                                            error = expected.message ?: "Couldn't save"
                                            saving = false
                                        }
                                    }
                                },
                                modifier = Modifier.testTag("manual-entry-save"),
                            ) { Text("Save") }
                        }
                    }
                }
                if (sideBySide) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        pdf(Modifier.weight(1f).fillMaxHeight())
                        entry(Modifier.weight(1f).fillMaxHeight())
                    }
                } else {
                    Column(modifier = Modifier.fillMaxSize()) {
                        pdf(Modifier.weight(1f).fillMaxWidth())
                        entry(Modifier.weight(1.4f).fillMaxWidth())
                    }
                }
            }
        }
    }
}

private fun currentEmployer(
    kind: DocumentKind,
    payslip: PayslipFormState,
    p60: P60FormState,
) = if (kind == DocumentKind.PAYSLIP) payslip.employer.trim() else p60.employer.trim()

private fun currentNumber(
    kind: DocumentKind,
    payslip: PayslipFormState,
    p60: P60FormState,
) = if (kind == DocumentKind.PAYSLIP) payslip.employeeNumber.trim() else p60.employeeNumber.trim()

@Composable
private fun EmploymentPrefill(
    employments: List<String>,
    enabled: Boolean,
    onPick: (String) -> Unit,
    onPrefill: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (employments.isNotEmpty()) {
            Box {
                OutlinedButton(onClick = { open = true }, enabled = enabled, modifier = Modifier.testTag("manual-entry-employment")) {
                    Text("Use employment…")
                }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    employments.forEach { employment ->
                        DropdownMenuItem(
                            text = { Text(employment) },
                            onClick = {
                                open = false
                                onPick(employment)
                            },
                        )
                    }
                }
            }
        }
        OutlinedButton(onClick = onPrefill, enabled = enabled, modifier = Modifier.testTag("manual-entry-prefill")) {
            Text("Prefill from payslips around this date")
        }
    }
}

/** An imported document that a manual entry edits: the form starts as it is, of its kind. */
class ManualEntryInitial(
    val payslip: ManualPayslip? = null,
    val p60: ManualP60? = null,
    /** What the bank received for [payslip], when it disagrees with its net pay. */
    val paid: Money? = null,
    /** The payslip [payslip] edits, as it is saved: the form highlights what differs from it. */
    val savedPayslip: ManualPayslip? = null,
)

internal fun ManualEntryStart.withInitial(initial: ManualEntryInitial?): ManualEntryStart =
    if (initial == null || (initial.payslip == null && initial.p60 == null)) {
        this
    } else {
        ManualEntryStart(
            kind = if (initial.payslip != null) DocumentKind.PAYSLIP else DocumentKind.P60,
            payslip = initial.payslip ?: payslip,
            p60 = initial.p60 ?: p60,
            employment = employment,
            paid = initial.paid,
            savedPayslip = initial.savedPayslip,
        )
    }

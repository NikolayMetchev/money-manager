package com.moneymanager.ui.screens.payslips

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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.moneymanager.builtin.UkP60Strategies
import com.moneymanager.builtin.UkP60Strategies.ManualP60
import com.moneymanager.builtin.UkPayslipStrategies
import com.moneymanager.domain.model.Money
import com.moneymanager.reconciliation.P60Figure
import com.moneymanager.ui.util.formatAmount
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val NI_LETTER = Regex("^[A-Z]$")
private val TAX_CODE = Regex("^\\S+$")
private const val FIRST_TAX_YEAR = 1990
private const val LAST_TAX_YEAR = 2100

// An amount a P60 prints: not negative.
private fun p60AmountOf(text: String) = amountOf(text)?.takeIf { !text.trim().startsWith("-") }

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
    var taxYear by remember { mutableStateOf(draft.taxYear.toString()) }
    var taxCode by remember { mutableStateOf(draft.taxCode) }
    var niLetter by remember { mutableStateOf(draft.niLetter) }
    var lel by remember { mutableStateOf(draft.niBands.first.toString()) }
    var pt by remember { mutableStateOf(draft.niBands.second.toString()) }
    var uel by remember { mutableStateOf(draft.niBands.third.toString()) }
    val amounts =
        remember {
            P60Figure.entries.associateWith { figure ->
                mutableStateOf(UkPayslipStrategies.money(draft.amountOf(figure)))
            }
        }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val year = taxYear.trim().toIntOrNull()?.takeIf { it in FIRST_TAX_YEAR..LAST_TAX_YEAR }
    val bands = listOf(lel, pt, uel).map { it.trim().toLongOrNull()?.takeIf { value -> value >= 0 } }
    val parsed = amounts.mapValues { entry -> p60AmountOf(entry.value.value) }
    val validTaxAndNiCodes = TAX_CODE.matches(taxCode.trim()) && NI_LETTER.matches(niLetter.trim())
    val validAmounts = bands.all { it != null } && parsed.values.all { it != null }
    val validDetails = validTaxAndNiCodes && validAmounts && UkP60Strategies.readableEmployer(draft.employer)
    val p60 =
        if (year != null && validDetails) {
            draft.copy(
                taxYear = year,
                taxCode = taxCode.trim(),
                niLetter = niLetter.trim(),
                niBands = Triple(checkNotNull(bands[0]), checkNotNull(bands[1]), checkNotNull(bands[2])),
                pay = checkNotNull(parsed.getValue(P60Figure.PAY)),
                tax = checkNotNull(parsed.getValue(P60Figure.TAX)),
                employeeNi = checkNotNull(parsed.getValue(P60Figure.NATIONAL_INSURANCE)),
                studentLoan = checkNotNull(parsed.getValue(P60Figure.STUDENT_LOAN)),
                postgraduateLoan = checkNotNull(parsed.getValue(P60Figure.POSTGRADUATE_LOAN)),
            )
        } else {
            null
        }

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
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = taxYear,
                        onValueChange = { taxYear = it },
                        label = { Text("Tax year starting (YYYY)") },
                        isError = year == null,
                        singleLine = true,
                        enabled = !saving,
                        modifier = Modifier.weight(1f).testTag("p60-tax-year"),
                    )
                    OutlinedTextField(
                        value = taxCode,
                        onValueChange = { taxCode = it },
                        label = { Text("Final tax code") },
                        isError = !TAX_CODE.matches(taxCode.trim()),
                        singleLine = true,
                        enabled = !saving,
                        modifier = Modifier.weight(1f).testTag("p60-tax-code"),
                    )
                    OutlinedTextField(
                        value = niLetter,
                        onValueChange = { niLetter = it },
                        label = { Text("NI letter") },
                        isError = !NI_LETTER.matches(niLetter.trim()),
                        singleLine = true,
                        enabled = !saving,
                        modifier = Modifier.weight(1f).testTag("p60-ni-letter"),
                    )
                }
                Text("Earnings at the LEL, up to the PT and up to the UEL (whole £)", fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BandField("LEL", lel, { lel = it }, !saving, Modifier.weight(1f))
                    BandField("PT", pt, { pt = it }, !saving, Modifier.weight(1f))
                    BandField("UEL", uel, { uel = it }, !saving, Modifier.weight(1f))
                }
                P60Figure.entries.forEach { figure ->
                    val state = amounts.getValue(figure)
                    OutlinedTextField(
                        value = state.value,
                        onValueChange = { state.value = it },
                        label = { Text(figure.label) },
                        isError = p60AmountOf(state.value) == null,
                        supportingText =
                            payslips[figure]?.let {
                                ({ Text("${taxYearLabel(draft.taxYear)} payslips add up to ${formatAmount(it)}") })
                            },
                        singleLine = true,
                        enabled = !saving,
                        modifier = Modifier.fillMaxWidth().testTag("p60-amount-${figure.line.value}"),
                    )
                }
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

private fun ManualP60.amountOf(figure: P60Figure) =
    when (figure) {
        P60Figure.PAY -> pay
        P60Figure.TAX -> tax
        P60Figure.NATIONAL_INSURANCE -> employeeNi
        P60Figure.STUDENT_LOAN -> studentLoan
        P60Figure.POSTGRADUATE_LOAN -> postgraduateLoan
    }

@Composable
private fun BandField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    enabled: Boolean,
    modifier: Modifier,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        isError = value.trim().toLongOrNull()?.let { it >= 0 } != true,
        singleLine = true,
        enabled = enabled,
        modifier = modifier.testTag("p60-band-$label"),
    )
}

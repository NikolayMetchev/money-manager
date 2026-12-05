package com.moneymanager.ui.screens.payslips

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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

private val NI_LETTER = Regex("^[A-Z]$")
private val TAX_CODE = Regex("^\\S+$")
private const val FIRST_TAX_YEAR = 1990
private const val LAST_TAX_YEAR = 2100

// An amount a P60 prints: not negative.
private fun p60AmountOf(text: String) = amountOf(text)?.takeIf { !text.trim().startsWith("-") }

private fun ManualP60.amountOf(figure: P60Figure) =
    when (figure) {
        P60Figure.PAY -> pay
        P60Figure.TAX -> tax
        P60Figure.NATIONAL_INSURANCE -> employeeNi
        P60Figure.STUDENT_LOAN -> studentLoan
        P60Figure.POSTGRADUATE_LOAN -> postgraduateLoan
    }

/** What the P60 form holds as typed. [apply] replaces all of it from a draft (a prefill). */
internal class P60FormState(
    draft: ManualP60,
) {
    var employer by mutableStateOf(draft.employer)
    var employeeNumber by mutableStateOf(draft.employeeNumber)
    var taxYear by mutableStateOf(draft.taxYear.toString())
    var taxCode by mutableStateOf(draft.taxCode)
    var niLetter by mutableStateOf(draft.niLetter)
    var lel by mutableStateOf(draft.niBands.first.toString())
    var pt by mutableStateOf(draft.niBands.second.toString())
    var uel by mutableStateOf(draft.niBands.third.toString())
    val amounts = P60Figure.entries.associateWith { mutableStateOf("") }

    init {
        apply(draft)
    }

    fun apply(draft: ManualP60) {
        employer = draft.employer
        employeeNumber = draft.employeeNumber
        taxYear = draft.taxYear.toString()
        taxCode = draft.taxCode
        niLetter = draft.niLetter
        lel = draft.niBands.first.toString()
        pt = draft.niBands.second.toString()
        uel = draft.niBands.third.toString()
        amounts.forEach { [figure, state] -> state.value = UkPayslipStrategies.money(draft.amountOf(figure)) }
    }

    val year: Int? get() = taxYear.trim().toIntOrNull()?.takeIf { it in FIRST_TAX_YEAR..LAST_TAX_YEAR }
    val employeeNumberValid: Boolean get() = employeeNumber.trim().let { it.isNotEmpty() && it.all(Char::isLetterOrDigit) }
    val employmentValid: Boolean get() = UkP60Strategies.readableEmployer(employer) && employeeNumberValid

    /** The P60 as typed, or null while anything in it is missing or unreadable. */
    fun toP60(): ManualP60? {
        val bands = listOf(lel, pt, uel).map { it.trim().toLongOrNull()?.takeIf { value -> value >= 0 } }
        val parsed = amounts.mapValues { entry -> p60AmountOf(entry.value.value) }
        val year = year
        val valid =
            TAX_CODE.matches(taxCode.trim()) &&
                NI_LETTER.matches(niLetter.trim()) &&
                bands.all { it != null } &&
                parsed.values.all { it != null } &&
                employmentValid
        return if (year != null && valid) {
            ManualP60(
                employer = employer,
                employeeNumber = employeeNumber.trim(),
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
    }
}

/**
 * The P60's fields. [payslips] is what the tax year's ([payslipsYear]) payslips add up to, shown under the figure it should equal.
 * With [editableEmployment] (a P60 read from a PDF) the employer and employee number can be changed too.
 */
@Composable
internal fun P60Form(
    state: P60FormState,
    payslips: Map<P60Figure, Money>,
    payslipsYear: Int,
    enabled: Boolean,
    editableEmployment: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (editableEmployment) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = state.employer,
                    onValueChange = { state.employer = it },
                    label = { Text("Employer") },
                    isError = !UkP60Strategies.readableEmployer(state.employer),
                    singleLine = true,
                    enabled = enabled,
                    modifier = Modifier.weight(2f).testTag("p60-employer"),
                )
                OutlinedTextField(
                    value = state.employeeNumber,
                    onValueChange = { state.employeeNumber = it },
                    label = { Text("Employee number") },
                    isError = !state.employeeNumberValid,
                    supportingText = if (state.employeeNumberValid) null else ({ Text("Letters and digits only") }),
                    singleLine = true,
                    enabled = enabled,
                    modifier = Modifier.weight(1f).testTag("p60-employee-number"),
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = state.taxYear,
                onValueChange = { state.taxYear = it },
                label = { Text("Tax year starting (YYYY)") },
                isError = state.year == null,
                singleLine = true,
                enabled = enabled,
                modifier = Modifier.weight(1f).testTag("p60-tax-year"),
            )
            OutlinedTextField(
                value = state.taxCode,
                onValueChange = { state.taxCode = it },
                label = { Text("Final tax code") },
                isError = !TAX_CODE.matches(state.taxCode.trim()),
                singleLine = true,
                enabled = enabled,
                modifier = Modifier.weight(1f).testTag("p60-tax-code"),
            )
            OutlinedTextField(
                value = state.niLetter,
                onValueChange = { state.niLetter = it },
                label = { Text("NI letter") },
                isError = !NI_LETTER.matches(state.niLetter.trim()),
                singleLine = true,
                enabled = enabled,
                modifier = Modifier.weight(1f).testTag("p60-ni-letter"),
            )
        }
        Text("Earnings at the LEL, up to the PT and up to the UEL (whole £)", fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BandField("LEL", state.lel, { state.lel = it }, enabled, Modifier.weight(1f))
            BandField("PT", state.pt, { state.pt = it }, enabled, Modifier.weight(1f))
            BandField("UEL", state.uel, { state.uel = it }, enabled, Modifier.weight(1f))
        }
        P60Figure.entries.forEach { figure ->
            val amount = state.amounts.getValue(figure)
            OutlinedTextField(
                value = amount.value,
                onValueChange = { amount.value = it },
                label = { Text(figure.label) },
                isError = p60AmountOf(amount.value) == null,
                supportingText =
                    payslips[figure]?.let {
                        ({ Text("${taxYearLabel(payslipsYear)} payslips add up to ${formatAmount(it)}") })
                    },
                singleLine = true,
                enabled = enabled,
                modifier = Modifier.fillMaxWidth().testTag("p60-amount-${figure.line.value}"),
            )
        }
    }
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

package com.moneymanager.ui.screens.payslips

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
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
import kotlinx.datetime.LocalDate

/** One editable line: its label and amount as typed. */
internal class ItemDraft(
    label: String,
    amount: String,
) {
    var label by mutableStateOf(label)
    var amount by mutableStateOf(amount)

    fun parsed(readable: (String) -> Boolean = UkPayslipStrategies::readableLabel): ManualItem? =
        amountOf(amount)?.let { ManualItem(label.trim(), it) }?.takeIf { readable(it.label) }
}

// Up to two decimal places, as a payslip prints them; a minus for a line going the other way.
private val AMOUNT = Regex("""^-?\d+(\.\d{1,2})?$""")

internal fun amountOf(text: String): BigDecimal? =
    text
        .trim()
        .replace(",", "")
        .takeIf { AMOUNT.matches(it) }
        ?.let { BigDecimal(it) }

private val PERIOD_KINDS = listOf("Week", "Month")

/**
 * What the payslip form holds as typed. [apply] replaces all of it from a draft (a prefill), so a form can be started
 * again from the payslips around a date without being recreated.
 */
internal class PayslipFormState(
    draft: ManualPayslip,
) {
    var employer by mutableStateOf(draft.employer)
    var employeeNumber by mutableStateOf(draft.employeeNumber)
    var periodKind by mutableStateOf(draft.periodKind)
    var payDate by mutableStateOf(draft.payDate.toString())
    var periodNumber by mutableStateOf(draft.periodNumber.toString())
    val earnings: SnapshotStateList<ItemDraft> = mutableStateListOf()
    val deductions: SnapshotStateList<ItemDraft> = mutableStateListOf()

    val employerContributions: SnapshotStateList<ItemDraft> = mutableStateListOf()

    // Blank when the payslip prints none.
    var grossTaxable by mutableStateOf("")
    val accumulations: SnapshotStateList<ItemDraft> = mutableStateListOf()

    init {
        apply(draft)
    }

    fun apply(draft: ManualPayslip) {
        employer = draft.employer
        employeeNumber = draft.employeeNumber
        periodKind = draft.periodKind
        payDate = draft.payDate.toString()
        periodNumber = draft.periodNumber.toString()
        earnings.clear()
        earnings.addAll(draft.earnings.map { ItemDraft(it.label, UkPayslipStrategies.money(it.amount)) })
        deductions.clear()
        deductions.addAll(draft.deductions.map { ItemDraft(it.label, UkPayslipStrategies.money(it.amount)) })
        employerContributions.clear()
        employerContributions.addAll(draft.employerContributions.map { ItemDraft(it.label, UkPayslipStrategies.money(it.amount)) })
        grossTaxable = draft.grossTaxable?.let(UkPayslipStrategies::money).orEmpty()
        accumulations.clear()
        accumulations.addAll(draft.accumulations.map { ItemDraft(it.label, UkPayslipStrategies.money(it.amount)) })
    }

    val date: LocalDate? get() = runCatching { LocalDate.parse(payDate.trim()) }.getOrNull()
    val period: Int? get() = periodNumber.trim().toIntOrNull()?.takeIf { it > 0 }
    val employeeNumberValid: Boolean get() = employeeNumber.trim().let { it.isNotEmpty() && it.all(Char::isLetterOrDigit) }
    val grossTaxableValid: Boolean get() = grossTaxable.isBlank() || amountOf(grossTaxable) != null

    private val parsedEarnings get() = earnings.map { it.parsed() }
    private val parsedDeductions get() = deductions.map { it.parsed() }

    // The line rules read an amount below the totals as positive money, so a negative one would silently not import.
    private val parsedContributions
        get() =
            employerContributions.map { draft ->
                draft.parsed(UkPayslipStrategies::readableEmployerContribution)?.takeIf { it.amount >= BigDecimal.ZERO }
            }
    private val parsedAccumulations get() = accumulations.map { it.parsed(UkPayslipStrategies::accumulationLabelReadable) }

    /**
     * What stops the payslip saving, one sentence each, so a form whose fault isn't on screen (no earnings at all, a
     * field scrolled out of view) says why instead of leaving Save greyed out.
     */
    val problems: List<String>
        get() =
            buildList {
                if (!UkPayslipStrategies.readableLabel(employer.trim())) {
                    add(
                        "The employer must start with a letter and have no double spaces.",
                    )
                }
                if (!employeeNumberValid) add("The employee number must be letters and digits only.")
                if (date == null) add("The pay day must be a date, YYYY-MM-DD.")
                if (period == null) add("The tax ${periodKind.lowercase()} must be a number above 0.")
                if (earnings.isEmpty()) add("Add at least one earning.")
                if (parsedEarnings.any { it == null }) add("An earning has an unreadable name or amount.")
                if (parsedDeductions.any { it == null }) add("A deduction has an unreadable name or amount.")
                val readContributions = employerContributions.map { it.parsed(UkPayslipStrategies::readableEmployerContribution) }
                if (readContributions.any { it == null }) add("An employer contribution has an unreadable name or amount.")
                if (readContributions.any { it != null && it.amount < BigDecimal.ZERO }) add("An employer contribution can't be negative.")
                if (!grossTaxableValid) add("The taxable pay must be an amount, or blank.")
                if (parsedAccumulations.any { it == null }) add("A running total has an unreadable name or amount.")
            }

    /** The payslip as typed, or null while anything in it is missing or unreadable ([problems] says what). */
    fun toPayslip(): ManualPayslip? {
        val date = date
        val period = period
        return if (date != null && period != null && problems.isEmpty()) {
            ManualPayslip(
                employer = employer.trim(),
                employeeNumber = employeeNumber.trim(),
                payDate = date,
                periodKind = periodKind,
                periodNumber = period,
                earnings = parsedEarnings.filterNotNull(),
                deductions = parsedDeductions.filterNotNull(),
                employerContributions = parsedContributions.filterNotNull(),
                grossTaxable = amountOf(grossTaxable),
                accumulations = parsedAccumulations.filterNotNull(),
            )
        } else {
            null
        }
    }
}

/**
 * The payslip's fields: pay day, tax period and every earning and deduction, with the gross and net totals under them.
 * With [editableEmployment] (a payslip read from a PDF, whose employer the reading may have got wrong) the employer,
 * employee number and week or month can be changed too.
 */
@Composable
internal fun PayslipForm(
    state: PayslipFormState,
    editableEmployment: Boolean,
    enabled: Boolean = true,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (editableEmployment) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = state.employer,
                    onValueChange = { state.employer = it },
                    label = { Text("Employer") },
                    isError = !UkPayslipStrategies.readableLabel(state.employer.trim()),
                    singleLine = true,
                    enabled = enabled,
                    modifier = Modifier.weight(2f).testTag("payslip-employer"),
                )
                OutlinedTextField(
                    value = state.employeeNumber,
                    onValueChange = { state.employeeNumber = it },
                    label = { Text("Employee number") },
                    isError = !state.employeeNumberValid,
                    supportingText = if (state.employeeNumberValid) null else ({ Text("Letters and digits only") }),
                    singleLine = true,
                    enabled = enabled,
                    modifier = Modifier.weight(1f).testTag("payslip-employee-number"),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Paid by the")
                PERIOD_KINDS.forEach { kind ->
                    FilterChip(
                        selected = state.periodKind == kind,
                        onClick = { state.periodKind = kind },
                        enabled = enabled,
                        label = { Text(kind.lowercase()) },
                        modifier = Modifier.testTag("payslip-kind-${kind.lowercase()}"),
                    )
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = state.payDate,
                onValueChange = { state.payDate = it },
                label = { Text("Pay day (YYYY-MM-DD)") },
                isError = state.date == null,
                singleLine = true,
                enabled = enabled,
                modifier = Modifier.weight(2f).testTag("payslip-pay-day"),
            )
            OutlinedTextField(
                value = state.periodNumber,
                onValueChange = { state.periodNumber = it },
                label = { Text("Tax ${state.periodKind.lowercase()}") },
                isError = state.period == null,
                singleLine = true,
                enabled = enabled,
                modifier = Modifier.weight(1f).testTag("payslip-period"),
            )
        }
        ItemList("Earnings", state.earnings, "payslip-earning", enabled)
        ItemList("Deductions", state.deductions, "payslip-deduction", enabled)
        ItemList(
            "Employer contributions",
            state.employerContributions,
            "payslip-employer-contribution",
            enabled,
            readable = UkPayslipStrategies::readableEmployerContribution,
            hint = "Start with ER-, Employer or NI, e.g. ER-Royal London Employer or NI (Category A)",
            amountValid = { it >= BigDecimal.ZERO },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = state.grossTaxable,
                onValueChange = { state.grossTaxable = it },
                label = { Text("Taxable pay (if printed)") },
                supportingText = { Text("Worked out from the running totals when it isn't printed") },
                isError = !state.grossTaxableValid,
                singleLine = true,
                enabled = enabled,
                modifier = Modifier.weight(1f).testTag("payslip-gross-taxable"),
            )
        }
        ItemList(
            "Running totals",
            state.accumulations,
            "payslip-accumulation",
            enabled,
            readable = UkPayslipStrategies::accumulationLabelReadable,
            hint = "The tax year to date: Gross Pay, Taxable Pay, Tax, NIC, Employee's NI, Employer's NI or ER-…",
        )
        val payslip = state.toPayslip()
        if (payslip != null) {
            Text(
                "Gross ${UkPayslipStrategies.money(payslip.gross)} · Net ${UkPayslipStrategies.money(payslip.net)}",
                fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("payslip-totals"),
            )
        } else {
            Text(
                state.problems.joinToString("\n"),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag("payslip-problems"),
            )
        }
    }
}

@Composable
private fun ItemList(
    title: String,
    items: SnapshotStateList<ItemDraft>,
    tag: String,
    enabled: Boolean,
    readable: (String) -> Boolean = UkPayslipStrategies::readableLabel,
    hint: String = "Start with a letter; no double spaces",
    amountValid: (BigDecimal) -> Boolean = { true },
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
                enabled = enabled,
                isError = !readable(item.label.trim()),
                supportingText = if (readable(item.label.trim())) null else ({ Text(hint) }),
                modifier = Modifier.weight(2f).testTag("$tag-label"),
            )
            OutlinedTextField(
                value = item.amount,
                onValueChange = { item.amount = it },
                singleLine = true,
                enabled = enabled,
                isError = amountOf(item.amount)?.let(amountValid) != true,
                modifier = Modifier.weight(1f).testTag("$tag-amount"),
            )
            TextButton(onClick = { items.removeAt(index) }, enabled = enabled) { Text("Remove") }
        }
    }
    TextButton(
        onClick = { items.add(ItemDraft("", "0.00")) },
        enabled = enabled,
        modifier = Modifier.padding(start = 0.dp).testTag("$tag-add"),
    ) {
        Text("Add ${title.lowercase().removeSuffix("s")}")
    }
}

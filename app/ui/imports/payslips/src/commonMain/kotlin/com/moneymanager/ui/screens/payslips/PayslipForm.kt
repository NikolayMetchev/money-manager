package com.moneymanager.ui.screens.payslips

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.builtin.UkPayslipStrategies
import com.moneymanager.builtin.UkPayslipStrategies.ManualItem
import com.moneymanager.builtin.UkPayslipStrategies.ManualPayslip
import com.moneymanager.ui.components.DateTimePickerField
import kotlinx.datetime.atTime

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
 * again from the payslips around a date without being recreated. Against [saved], the payslip it edits as saved, it says
 * which fields were changed.
 */
internal class PayslipFormState(
    draft: ManualPayslip,
    // The payslip as it is saved, when the form edits one: what differs from it is highlighted.
    val saved: ManualPayslip? = null,
) {
    var employer by mutableStateOf(draft.employer)
    var employeeNumber by mutableStateOf(draft.employeeNumber)
    var periodKind by mutableStateOf(draft.periodKind)
    var date by mutableStateOf(draft.payDate)
    var periodNumber by mutableStateOf("")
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
        date = draft.payDate
        // Blank when nothing could tell the period, so the form asks for it.
        periodNumber =
            draft.periodNumber
                .takeIf { it > 0 }
                ?.toString()
                .orEmpty()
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

    val period: Int? get() = periodNumber.trim().toIntOrNull()?.takeIf { it > 0 }
    val employeeNumberValid: Boolean get() = employeeNumber.trim().let { it.isNotEmpty() && it.all(Char::isLetterOrDigit) }
    val grossTaxableValid: Boolean get() = grossTaxable.isBlank() || amountOf(grossTaxable) != null

    val employerChanged: Boolean get() = saved != null && employer.trim() != saved.employer
    val employeeNumberChanged: Boolean get() = saved != null && employeeNumber.trim() != saved.employeeNumber
    val periodKindChanged: Boolean get() = saved != null && periodKind != saved.periodKind
    val dateChanged: Boolean get() = saved != null && date != saved.payDate
    val periodChanged: Boolean get() = saved != null && period != saved.periodNumber
    val grossTaxableChanged: Boolean get() = saved != null && !sameAmount(amountOf(grossTaxable), saved.grossTaxable)

    /** Whether anything differs from [saved]. */
    val changed: Boolean
        get() =
            saved != null &&
                (
                    employerChanged || employeeNumberChanged || periodKindChanged ||
                        dateChanged || periodChanged || grossTaxableChanged ||
                        compareLines(earnings, saved.earnings).any || compareLines(deductions, saved.deductions).any ||
                        compareLines(employerContributions, saved.employerContributions).any ||
                        compareLines(accumulations, saved.accumulations).any
                )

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
        val period = period
        return if (period != null && problems.isEmpty()) {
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
 * employee number and week or month can be changed too. [paid] is what the bank received for it, when it
 * disagrees with the payslip: the difference from the net pay is shown as the form changes.
 */
@Composable
internal fun PayslipForm(
    state: PayslipFormState,
    editableEmployment: Boolean,
    enabled: Boolean = true,
    paid: BigDecimal? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.changed) {
            Text(
                "Highlighted: changed from the saved payslip",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier =
                    Modifier
                        .background(MaterialTheme.colorScheme.tertiaryContainer, RoundedCornerShape(4.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .testTag("payslip-changed-legend"),
            )
        }
        if (editableEmployment) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = state.employer,
                    onValueChange = { state.employer = it },
                    label = { Text("Employer") },
                    isError = !UkPayslipStrategies.readableLabel(state.employer.trim()),
                    singleLine = true,
                    enabled = enabled,
                    modifier = Modifier.weight(2f).changedMark(state.employerChanged).testTag("payslip-employer"),
                )
                OutlinedTextField(
                    value = state.employeeNumber,
                    onValueChange = { state.employeeNumber = it },
                    label = { Text("Employee number") },
                    isError = !state.employeeNumberValid,
                    supportingText = if (state.employeeNumberValid) null else ({ Text("Letters and digits only") }),
                    singleLine = true,
                    enabled = enabled,
                    modifier = Modifier.weight(1f).changedMark(state.employeeNumberChanged).testTag("payslip-employee-number"),
                )
                Spacer(Modifier.width(REMOVE_BUTTON_WIDTH))
            }
            Row(
                modifier = Modifier.changedMark(state.periodKindChanged),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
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
            DateTimePickerField(
                value = state.date.atTime(0, 0),
                onValueChange = { state.date = it.date },
                dateLabel = "Pay day",
                showTime = false,
                enabled = enabled,
                modifier = Modifier.weight(2f).changedMark(state.dateChanged).testTag("payslip-pay-day"),
            )
            OutlinedTextField(
                value = state.periodNumber,
                onValueChange = { state.periodNumber = it },
                label = { Text("Tax ${state.periodKind.lowercase()}") },
                isError = state.period == null,
                singleLine = true,
                enabled = enabled,
                modifier = Modifier.weight(1f).changedMark(state.periodChanged).testTag("payslip-period"),
            )
            Spacer(Modifier.width(REMOVE_BUTTON_WIDTH))
        }
        ItemList("Earnings", state.earnings, "payslip-earning", enabled, total = "Total earnings", saved = state.saved?.earnings)
        ItemList("Deductions", state.deductions, "payslip-deduction", enabled, total = "Total deductions", saved = state.saved?.deductions)
        ItemList(
            "Employer contributions",
            state.employerContributions,
            "payslip-employer-contribution",
            enabled,
            readable = UkPayslipStrategies::readableEmployerContribution,
            hint = "Start with ER-, Employer or NI, e.g. ER-Royal London Employer or NI (Category A)",
            amountValid = { it >= BigDecimal.ZERO },
            saved = state.saved?.employerContributions,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AmountField(
                value = state.grossTaxable,
                onValueChange = { state.grossTaxable = it },
                label = { Text("Taxable pay (if printed)") },
                supportingText = { Text("Worked out from the running totals when it isn't printed") },
                isError = !state.grossTaxableValid,
                enabled = enabled,
                modifier = Modifier.weight(1f).changedMark(state.grossTaxableChanged).testTag("payslip-gross-taxable"),
            )
            Spacer(Modifier.width(REMOVE_BUTTON_WIDTH))
        }
        ItemList(
            "Running totals",
            state.accumulations,
            "payslip-accumulation",
            enabled,
            readable = UkPayslipStrategies::accumulationLabelReadable,
            hint = "The tax year to date: Gross Pay, Taxable Pay, Tax, NIC, Employee's NI, Employer's NI or ER-…",
            saved = state.saved?.accumulations,
        )
        val payslip = state.toPayslip()
        if (payslip != null) {
            Text(
                "Gross ${UkPayslipStrategies.money(payslip.gross)} · Net ${UkPayslipStrategies.money(payslip.net)}",
                fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("payslip-totals"),
            )
            paid?.let { PaidDifference(it, payslip.net) }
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
    // Shown read-only under the lines, to check against the total the payslip prints.
    total: String? = null,
    // The lines as saved, when the form edits a payslip: a line not among them is highlighted.
    saved: List<ManualItem>? = null,
) {
    val comparison = saved?.let { compareLines(items, it) }
    Text(title, fontWeight = FontWeight.Bold)
    // One fixed caption instead of per-field supporting text: a hint that wraps resizes its field as it appears.
    Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    items.forEachIndexed { index, item ->
        Row(
            modifier = Modifier.fillMaxWidth().changedMark(comparison?.changed?.contains(index) == true),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = item.label,
                onValueChange = { item.label = it },
                singleLine = true,
                enabled = enabled,
                isError = !readable(item.label.trim()),
                // A fixed height: with some desktop fonts an empty field measures 2dp taller than one holding text, so the row
                // would jump as the first letter is typed.
                modifier = Modifier.weight(2f).height(OutlinedTextFieldDefaults.MinHeight).testTag("$tag-label"),
            )
            AmountField(
                value = item.amount,
                onValueChange = { item.amount = it },
                enabled = enabled,
                isError = amountOf(item.amount)?.let(amountValid) != true,
                modifier = Modifier.weight(1f).height(OutlinedTextFieldDefaults.MinHeight).testTag("$tag-amount"),
            )
            IconButton(onClick = { items.removeAt(index) }, enabled = enabled) {
                Icon(Icons.Default.Close, contentDescription = "Remove", tint = MaterialTheme.colorScheme.error)
            }
        }
    }
    comparison?.removed.orEmpty().forEach { line ->
        Text(
            "Saved as ${line.label} ${UkPayslipStrategies.money(line.amount)}, now changed or removed",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
            modifier =
                Modifier
                    .background(MaterialTheme.colorScheme.tertiaryContainer, RoundedCornerShape(4.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .testTag("$tag-removed"),
        )
    }
    total?.let { ItemsTotal(it, items, "$tag-total") }
    TextButton(
        onClick = { items.add(ItemDraft("", "0.00")) },
        enabled = enabled,
        modifier = Modifier.padding(start = 0.dp).testTag("$tag-add"),
    ) {
        Text("Add ${title.lowercase().removeSuffix("s")}")
    }
}

/**
 * [label] and the sum of [items]' amounts, read-only, under their amounts. A line whose amount can't be read yet adds
 * nothing (its field is already marked), so the total follows the lines as they're typed.
 */
@Composable
private fun ItemsTotal(
    label: String,
    items: List<ItemDraft>,
    tag: String,
) {
    val sum = items.mapNotNull { amountOf(it.amount) }.fold(BigDecimal.ZERO, BigDecimal::plus)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(label, fontWeight = FontWeight.Bold, textAlign = TextAlign.End, modifier = Modifier.weight(2f))
        Text(
            UkPayslipStrategies.money(sum),
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f).padding(horizontal = 16.dp).testTag(tag),
        )
        // Where the lines' remove buttons are, so the total sits under their amounts.
        Spacer(Modifier.width(REMOVE_BUTTON_WIDTH))
    }
}

private val REMOVE_BUTTON_WIDTH = 48.dp

/** What the bank received for the payslip and how far that is from its [net] pay. */
@Composable
private fun PaidDifference(
    paid: BigDecimal,
    net: BigDecimal,
) {
    val difference = paid - net
    val agrees = difference.compareTo(BigDecimal.ZERO) == 0
    Text(
        "The bank received ${UkPayslipStrategies.money(paid)}: " +
            if (agrees) "the same as the net pay." else "${differenceFromNetPay(difference, UkPayslipStrategies.money(difference.abs()))}.",
        color = if (agrees) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.testTag("payslip-paid"),
    )
}

/** [difference] (the bank's payment less the net pay), [shown] as its size, in words. */
internal fun differenceFromNetPay(
    difference: BigDecimal,
    shown: String,
): String = "$shown ${if (difference < BigDecimal.ZERO) "less" else "more"} than the net pay"

private fun sameAmount(
    a: BigDecimal?,
    b: BigDecimal?,
): Boolean = if (a == null || b == null) a == b else a.compareTo(b) == 0

// The saved line [item] still is: one of the same label (case aside) and amount.
private fun ItemDraft.matches(saved: ManualItem): Boolean =
    label.trim().equals(saved.label, ignoreCase = true) && sameAmount(amountOf(amount), saved.amount)

/**
 * Lines against the saved payslip's, each saved line matched by at most one line (so a duplicate added or removed shows):
 * [changed] holds the indices of lines no saved line matches (added or changed), [removed] the saved lines no line
 * matches (removed, or changed: the changed one is highlighted where it is).
 */
internal class LineComparison(
    val changed: Set<Int>,
    val removed: List<ManualItem>,
) {
    val any: Boolean get() = changed.isNotEmpty() || removed.isNotEmpty()
}

/** [items] against the saved payslip's lines [saved]. */
internal fun compareLines(
    items: List<ItemDraft>,
    saved: List<ManualItem>,
): LineComparison {
    val unused = saved.indices.toMutableList()
    val changed =
        items.indices.filterTo(mutableSetOf()) { index ->
            val match = unused.firstOrNull { items[index].matches(saved[it]) }
            if (match != null) unused.remove(match)
            match == null
        }
    return LineComparison(changed, unused.map { saved[it] })
}

/** Tints a field that differs from the saved payslip, and says so to accessibility (and tests). */
@Composable
internal fun Modifier.changedMark(changed: Boolean): Modifier =
    if (changed) {
        background(MaterialTheme.colorScheme.tertiaryContainer, RoundedCornerShape(4.dp))
            .semantics { stateDescription = CHANGED }
    } else {
        this
    }

internal const val CHANGED = "Changed from the saved payslip"

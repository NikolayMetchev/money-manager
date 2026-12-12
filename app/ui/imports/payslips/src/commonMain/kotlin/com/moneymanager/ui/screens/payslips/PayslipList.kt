package com.moneymanager.ui.screens.payslips

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.moneymanager.domain.model.Money
import com.moneymanager.reconciliation.EmploymentPayslips
import com.moneymanager.ui.util.formatAmount

/**
 * One employment in the list: a header that folds it, then its payslips newest first under a header per tax year that
 * folds that year (each starts folded), with each missing period and unexplained salary payment where it falls. With [toCheckOnly], a tax
 * year's matched payslips fold into one row that opens the whole year; the selected one stays out of that fold, so what
 * the detail shows is in the list unless its tax year is folded.
 */
internal fun LazyListScope.employmentBranch(
    employment: EmploymentPayslips,
    expanded: MutableMap<String, Boolean>,
    toCheckOnly: Boolean,
    selectedKey: String,
    onSelect: (String) -> Unit,
) {
    val open = expanded[employment.employment] ?: true
    item(key = "employment|${employment.employment}") {
        EmploymentHeader(employment, open) { expanded[employment.employment] = !open }
    }
    if (!open) return
    val byTaxYear = employment.entries().sortedByDescending { it.date }.groupBy { it.taxYear }
    byTaxYear.forEach { [taxYear, rows] ->
        val yearKey = "employment|${employment.employment}|$taxYear"
        val totals = employment.yearTotals().firstOrNull { it.taxYear == taxYear }
        // Folded until opened, so the list starts as one line per tax year.
        val yearOpen = expanded[yearKey] ?: false
        item(key = yearKey) {
            TaxYearHeader(taxYear, totals, yearOpen, chosen = totals?.key == selectedKey, onSelect = onSelect) {
                expanded[yearKey] = !yearOpen
            }
        }
        if (!yearOpen) return@forEach
        val settled = if (toCheckOnly) rows.filter { it.status == PayslipStatus.SETTLED && it.key != selectedKey } else emptyList()
        val foldKey = "$yearKey|settled"
        val foldOpen = expanded[foldKey] ?: false
        if (settled.isNotEmpty()) {
            item(key = foldKey) { SettledFold(settled, foldOpen) { expanded[foldKey] = !foldOpen } }
        }
        val shown = if (foldOpen) rows else rows - settled.toSet()
        items(shown, key = { it.key }) { entry ->
            PayslipRow(entry, chosen = entry.key == selectedKey) { onSelect(entry.key) }
        }
    }
}

/**
 * "Tax year 2024/25", which folds the year's payslips away, with a way to its running totals when its payslips have any
 * to check.
 */
@Composable
private fun TaxYearHeader(
    taxYear: String,
    totals: YearTotals?,
    open: Boolean,
    chosen: Boolean,
    onSelect: (String) -> Unit,
    onToggle: () -> Unit,
) {
    val turn by animateFloatAsState(if (open) 90f else 0f)
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier =
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(50))
                    .clickable(onClick = onToggle)
                    .padding(vertical = 4.dp)
                    .testTag("payslip-tax-year"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "›",
                modifier = Modifier.width(16.dp).rotate(turn),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Overline("Tax year $taxYear")
        }
        if (totals == null) return@Row
        val problems = totals.payslips.count { it.runningTotalsNeedAttention }
        val colors = MaterialTheme.colorScheme
        Text(
            if (problems > 0) "Running totals · $problems ›" else "Running totals ›",
            modifier =
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (chosen) colors.secondaryContainer else Color.Transparent)
                    .clickable { onSelect(totals.key) }
                    .padding(horizontal = 10.dp, vertical = 3.dp)
                    .testTag("payslip-running-totals-year"),
            style = MaterialTheme.typography.labelSmall,
            color = if (problems > 0) toneOf(PayslipStatus.PROBLEM).content else colors.primary,
            maxLines = 1,
        )
    }
}

/** "4 matched  Jun – Sep 2024": a tax year's payslips that need nothing, which opens to show the whole year. */
@Composable
private fun SettledFold(
    rows: List<PayslipEntry>,
    open: Boolean,
    onToggle: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val tone = toneOf(PayslipStatus.SETTLED)
    val turn by animateFloatAsState(if (open) 90f else 0f)
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, top = 2.dp, bottom = 2.dp)
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onToggle)
                .border(1.dp, colors.outlineVariant.copy(alpha = RUN_BORDER_ALPHA), RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 7.dp)
                .testTag("payslip-settled-fold"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.width(16.dp), contentAlignment = Alignment.CenterStart) {
            Text("✓", style = MaterialTheme.typography.labelLarge, color = tone.content)
        }
        val count = rows.size
        Text(
            "$count matched",
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = colors.onSurfaceVariant,
            maxLines = 1,
        )
        Text(
            monthSpan(rows.minOf { it.date }, rows.maxOf { it.date }),
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant,
            maxLines = 1,
        )
        Text(
            "›",
            modifier = Modifier.padding(start = 8.dp).rotate(turn),
            style = MaterialTheme.typography.titleSmall,
            color = colors.onSurfaceVariant,
        )
    }
}

private const val RUN_BORDER_ALPHA = 0.7f

@Composable
private fun EmploymentHeader(
    employment: EmploymentPayslips,
    open: Boolean,
    onToggle: () -> Unit,
) {
    val turn by animateFloatAsState(if (open) 90f else 0f)
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(top = 8.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onToggle)
                .padding(horizontal = 8.dp, vertical = 10.dp)
                .testTag("payslip-employment"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "›",
            modifier = Modifier.width(20.dp).rotate(turn),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                employerOf(employment.employment),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val count = employment.payslips.size
            Text(
                listOfNotNull(
                    employeeNumberOf(employment.employment)?.let { "Employee #$it" },
                    "$count payslip" + if (count == 1) "" else "s",
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val attention = employment.needsAttention
        if (attention > 0) {
            Pill("$attention to check", toneOf(PayslipStatus.PROBLEM), modifier = Modifier.padding(start = 8.dp))
        } else {
            Pill("All clear", toneOf(PayslipStatus.SETTLED), modifier = Modifier.padding(start = 8.dp))
        }
    }
}

@Composable
private fun PayslipRow(
    entry: PayslipEntry,
    chosen: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, top = 1.dp, bottom = 1.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (chosen) colors.secondaryContainer else Color.Transparent)
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .testTag("payslip-row"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val tone = toneOf(entry.status)
        Box(modifier = Modifier.width(16.dp), contentAlignment = Alignment.CenterStart) {
            if (entry is PayslipEntry.Imported) {
                Dot(tone.content)
            } else {
                // A gap: a ring rather than a dot, as there is no payslip there yet.
                Box(Modifier.size(8.dp).border(1.5.dp, tone.content, CircleShape))
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                entry.date.display(),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Medium,
                color = if (entry is PayslipEntry.Imported) colors.onSurface else colors.onSurfaceVariant,
                maxLines = 1,
            )
            entry.periodLabel?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1)
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                entry.amount?.let { formatAmount(it) } ?: "—",
                style = MaterialTheme.typography.bodyMedium.tabular(),
                fontWeight = FontWeight.Medium,
                color = if (entry is PayslipEntry.Missing) colors.onSurfaceVariant else colors.onSurface,
                maxLines = 1,
            )
            Text(
                entry.statusLabel,
                style = MaterialTheme.typography.labelSmall,
                color = tone.content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private val PayslipEntry.statusLabel: String
    get() =
        when (this) {
            is PayslipEntry.Imported -> {
                when {
                    payslip.imbalance?.isZero() == false -> "Doesn't add up"
                    payslip.runningTotalBreaks.isNotEmpty() -> "Running totals differ"
                    payslip.lacksRunningTotals -> "No running totals"
                    payslip.missingRunningTotals.isNotEmpty() -> "Running totals incomplete"
                    payslip.net == null -> "No net pay"
                    payslip.mismatchedPayment != null -> "Net pay mismatch" + (payslip.netDifference?.let { " · ${signed(it)}" }.orEmpty())
                    payslip.netMatched -> "Matched"
                    else -> "Not matched"
                }
            }

            is PayslipEntry.Missing -> {
                "Missing payslip"
            }

            is PayslipEntry.SalaryPayment -> {
                "Paid with no payslip"
            }
        }

private val PayslipEntry.status: PayslipStatus
    get() =
        when (this) {
            is PayslipEntry.Imported -> payslip.status
            is PayslipEntry.Missing, is PayslipEntry.SalaryPayment -> PayslipStatus.PROBLEM
        }

/** What the row's right-hand column shows: the net pay, what the bank received, or nothing for a gap. */
private val PayslipEntry.amount
    get() =
        when (this) {
            is PayslipEntry.Imported -> payslip.net?.amount
            is PayslipEntry.Missing -> null
            is PayslipEntry.SalaryPayment -> transfer.amount
        }

private val PayslipEntry.periodLabel: String?
    get() =
        when (this) {
            is PayslipEntry.Imported -> payslip.period?.toString()
            is PayslipEntry.Missing -> missing.period.toString()
            is PayslipEntry.SalaryPayment -> fillIn?.period?.toString()
        }

private val PayslipEntry.taxYear: String
    get() =
        when (this) {
            is PayslipEntry.Imported -> payslip.period?.taxYearLabel ?: taxYearOf(date)
            is PayslipEntry.Missing -> missing.period.taxYearLabel
            is PayslipEntry.SalaryPayment -> fillIn?.period?.taxYearLabel ?: taxYearOf(date)
        }

/** The switch over the list between what needs checking (matched payslips folded away) and every payslip. */
@Composable
internal fun ListFilter(
    toCheckOnly: Boolean,
    toCheck: Int,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    tagPrefix: String = "payslips",
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .background(colors.surfaceContainerHigh, RoundedCornerShape(50))
                .padding(3.dp),
    ) {
        Segment("To check", selected = toCheckOnly, tag = "$tagPrefix-filter-to-check", modifier = Modifier.weight(1f), onClick = {
            onChange(true)
        }) {
            if (toCheck > 0) Pill("$toCheck", toneOf(PayslipStatus.PROBLEM))
        }
        Segment("All", selected = !toCheckOnly, tag = "$tagPrefix-filter-all", modifier = Modifier.weight(1f), onClick = {
            onChange(false)
        })
    }
}

@Composable
private fun Segment(
    label: String,
    selected: Boolean,
    tag: String,
    modifier: Modifier,
    onClick: () -> Unit,
    trailing: @Composable () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier =
            modifier
                .clip(RoundedCornerShape(50))
                .background(if (selected) colors.surface else Color.Transparent)
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 7.dp)
                .testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) colors.onSurface else colors.onSurfaceVariant,
            maxLines = 1,
        )
        trailing()
    }
}

// [difference] with its sign.
internal fun signed(difference: Money): String = (if (difference.isNegative()) "-" else "+") + formatAmount(difference.abs())

package com.moneymanager.ui.screens.payslips

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.moneymanager.compose.scrollbar.HorizontalScrollbarForScrollState
import com.moneymanager.domain.model.Money
import com.moneymanager.reconciliation.RunningTotalCheck
import com.moneymanager.reconciliation.RunningTotalKey
import com.moneymanager.ui.navigation.linuxHorizontalScrollWheel
import com.moneymanager.ui.util.formatAmount

/**
 * A tax year's running totals as a grid: a row per payslip, a column per figure. Each cell is what the payslip prints,
 * with a tick where it adds up; the cell where a figure stops adding up is tinted, and the ones after it say how far
 * off they still are. A row opens its payslip.
 */
@Composable
internal fun RunningTotalsGrid(
    year: YearTotals,
    onSelect: (String) -> Unit,
) {
    val columns: List<Pair<RunningTotalKey, String>> =
        year.payslips
            .flatMap { it.runningTotals }
            .associate { it.key to it.label }
            .entries
            .sortedBy { it.key.figure?.ordinal ?: Int.MAX_VALUE }
            .map { it.key to it.value }
            // A year that prints none at all still says so against each payslip.
            .ifEmpty { listOf(RunningTotalKey(null) to "Running totals") }
    // How far each figure was out before the year's first payslip: pay from payslips that were never imported.
    val opening: Map<RunningTotalKey, Money> =
        columns
            .mapNotNull { [key, _] ->
                val checks = year.payslips.mapNotNull { payslip -> payslip.runningTotals.firstOrNull { it.key == key } }
                openingOf(checks)?.let { key to it }
            }.toMap()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column {
            Overline("Running totals  ·  Tax year ${year.taxYear}", color = MaterialTheme.colorScheme.primary)
            Text(employerOf(year.employment), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Text(
                "What each payslip prints to date, checked against the payslips' own lines",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val sideways = rememberScrollState()
        // Above the rows, not under them: a year of weekly pay would put it far off the screen.
        HorizontalScrollbarForScrollState(sideways, Modifier.fillMaxWidth())
        Column(modifier = Modifier.linuxHorizontalScrollWheel(sideways).horizontalScroll(sideways).testTag("payslip-running-totals-grid")) {
            Row {
                GridCell("Payslip", align = TextAlign.Start, width = FIRST_COLUMN)
                columns.forEach { [_, label] -> GridCell(label, bold = true) }
            }
            if (opening.values.any { !it.isZero() }) {
                Row {
                    GridCell("Before the first payslip", align = TextAlign.Start, width = FIRST_COLUMN)
                    columns.forEach { [key, _] -> GridCell(opening[key]?.let { formatAmount(it) } ?: "—") }
                }
            }
            HorizontalDivider(modifier = Modifier.width(FIRST_COLUMN + COLUMN * columns.size))
            year.payslips.forEach { payslip ->
                Row(modifier = Modifier.clickable { onSelect(PayslipEntry.Imported(payslip).key) }) {
                    GridCell(
                        payslip.period?.toString() ?: "No period",
                        note = payslip.payDate.display(),
                        align = TextAlign.Start,
                        width = FIRST_COLUMN,
                    )
                    columns.forEach { [key, _] ->
                        val check = payslip.runningTotals.firstOrNull { it.key == key }
                        TotalCell(check, opening[key], noTotals = payslip.lacksRunningTotals)
                    }
                }
            }
        }
    }
}

// What the totals were out by before any payslip here: carried from the first total printed, or, where only one ever
// prints, that total less what the payslips up to it add. A figure some payslip doesn't give its own amount of (taxable
// pay that isn't printed) is taken on trust there, so it has nothing to be out by.
private fun openingOf(checks: List<RunningTotalCheck>): Money? {
    if (checks.any { it.period == null }) return null
    checks.firstNotNullOfOrNull { it.carried }?.let { return it }
    val at = checks.indexOfFirst { it.printed != null }
    val first = checks.getOrNull(at) ?: return null
    return first.printed?.let { printed -> checks.take(at + 1).mapNotNull { it.period }.fold(printed, Money::minus) }
}

@Composable
private fun TotalCell(
    check: RunningTotalCheck?,
    opening: Money?,
    noTotals: Boolean,
) {
    if (check == null || check.missing) {
        if (check == null && !noTotals) {
            GridCell("—")
        } else {
            GridCell(
                "Missing",
                note = check?.expected?.let { "should be ${formatAmount(it)}" },
                tone = toneOf(PayslipStatus.PROBLEM),
                outlined = true,
                tag = "payslip-grid-missing",
            )
        }
        return
    }
    val printed = check.printed?.let { formatAmount(it) } ?: "—"
    if (check.isBreak) {
        GridCell(
            printed,
            note = check.difference?.let { signed(it) + if (check.afterGap != null) " after a gap" else "" },
            tone = toneOf(if (check.afterGap == null) PayslipStatus.PROBLEM else PayslipStatus.UNMATCHED),
            tag = "payslip-grid-break",
        )
    } else {
        // Still out by what an earlier break left behind.
        val carried = check.carried?.let { carried -> opening?.let { carried - it } }?.takeUnless { it.isZero() }
        GridCell(printed, note = carried?.let { "${signed(it)} carried" } ?: if (check.difference != null) "✓" else null)
    }
}

@Composable
private fun GridCell(
    text: String,
    note: String? = null,
    align: TextAlign = TextAlign.End,
    width: Dp = COLUMN,
    bold: Boolean = false,
    tone: Tone? = null,
    outlined: Boolean = false,
    tag: String? = null,
) {
    val shape = RoundedCornerShape(8.dp)
    val colour =
        when {
            tone == null -> Modifier
            outlined -> Modifier.border(1.dp, tone.content, shape)
            else -> Modifier.background(tone.container, shape)
        }
    Column(
        modifier =
            Modifier
                .width(width)
                .padding(2.dp)
                .then(colour)
                .padding(horizontal = 8.dp, vertical = 6.dp)
                .then(tag?.let { Modifier.testTag(it) } ?: Modifier),
    ) {
        Text(
            text,
            modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.bodyMedium.tabular(),
            fontWeight = if (bold || tone != null) FontWeight.SemiBold else null,
            color = tone?.content ?: MaterialTheme.colorScheme.onSurface,
            textAlign = align,
        )
        note?.let {
            Text(
                it,
                modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.labelSmall,
                color = tone?.content ?: MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = align,
            )
        }
    }
}

private val FIRST_COLUMN = 150.dp
private val COLUMN = 140.dp

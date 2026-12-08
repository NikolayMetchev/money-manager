package com.moneymanager.ui.screens.payslips

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.PayslipTransfer
import com.moneymanager.reconciliation.MissingPayslip
import com.moneymanager.reconciliation.Payslip
import com.moneymanager.reconciliation.RunningTotalCheck
import com.moneymanager.ui.util.formatAmount

/** What is wrong with a payslip's running totals, in words, at the top of the payslip. */
@Composable
internal fun RunningTotalsNotice(
    payslip: Payslip,
    onShowMissing: (MissingPayslip) -> Unit,
    onEdit: () -> Unit,
) {
    val afterGap = payslip.runningTotals.filter { it.isBreak && it.afterGap != null }
    if (!payslip.runningTotalsNeedAttention && afterGap.isEmpty()) return
    val breaks = payslip.runningTotalBreaks
    val missing = payslip.missingRunningTotals
    val title =
        when {
            breaks.isNotEmpty() -> "The running totals stop adding up here"
            payslip.lacksRunningTotals -> "This payslip has no running totals"
            missing.isNotEmpty() -> "Some running totals are not on this payslip"
            else -> "The running totals include a missing payslip"
        }
    val tone = toneOf(if (payslip.runningTotalsNeedAttention) PayslipStatus.PROBLEM else PayslipStatus.UNMATCHED)
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = tone.container,
        contentColor = tone.content,
        modifier = Modifier.fillMaxWidth().testTag("payslip-running-total-break"),
    ) {
        Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            breaks.forEach { Text(breakMessage(it), style = MaterialTheme.typography.bodyMedium) }
            if (!payslip.lacksRunningTotals && missing.isNotEmpty()) {
                Text("Not printed: ${missing.joinToString { it.label }}.", style = MaterialTheme.typography.bodyMedium)
            }
            afterGap.firstNotNullOfOrNull { it.afterGap }?.let { gap ->
                Text(
                    "${afterGap.joinToString { it.label }} changed by a different amount than this payslip says, " +
                        "and the payslip for ${gap.period} before it is missing. Filling it in should explain this.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                TextButton(onClick = { onShowMissing(gap) }) { Text("Show the missing payslip") }
            }
            if (payslip.runningTotalsNeedAttention) {
                TextButton(onClick = onEdit, modifier = Modifier.testTag("payslip-check-figures")) { Text("Check the figures…") }
            }
        }
    }
}

private fun breakMessage(check: RunningTotalCheck): String {
    val printed = check.printed ?: return check.label
    val difference = check.difference ?: return check.label
    val direction = if (difference.isNegative()) "less" else "more"
    return "${check.label} to date says ${formatAmount(printed)}, ${formatAmount(difference.abs())} $direction " +
        "than the payslips add up to (${check.expected?.let { formatAmount(it) }})."
}

/**
 * Each running total the payslip prints, or should, beside the sum it should be: the total before it, plus what this
 * payslip's lines add. A broken one is tinted. Columns when [wide], else the sum under each figure.
 */
@Composable
internal fun RunningTotalsCard(
    payslip: Payslip,
    wide: Boolean,
    onOpen: (PayslipTransfer) -> Unit,
) {
    val checks = payslip.runningTotals
    if (checks.isEmpty()) return
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(modifier = Modifier.padding(vertical = 8.dp)) {
            Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp)) {
                Text("Running totals", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "The tax year to date, checked against the payslips",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (wide) {
                Row(modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp)) {
                    Heading("Figure", TextAlign.Start)
                    Heading("Before")
                    Heading("This payslip")
                    Heading("Should be")
                    Heading("Printed")
                    Heading("Difference")
                }
            }
            checks.forEach { check -> CheckRow(check, wide, onOpen) }
        }
    }
}

@Composable
private fun CheckRow(
    check: RunningTotalCheck,
    wide: Boolean,
    onOpen: (PayslipTransfer) -> Unit,
) {
    val tone =
        when {
            check.missing || (check.isBreak && check.afterGap == null) -> toneOf(PayslipStatus.PROBLEM)
            check.isBreak -> toneOf(PayslipStatus.UNMATCHED)
            else -> null
        }
    val modifier =
        Modifier
            .fillMaxWidth()
            .background(tone?.container ?: Color.Transparent)
            .then(check.transfer?.let { line -> Modifier.clickable { onOpen(line) } } ?: Modifier)
            .padding(horizontal = 18.dp, vertical = 8.dp)
            .testTag(if (tone == null) "payslip-running-total" else "payslip-running-total-problem")
    val verdict =
        when {
            check.missing -> "Missing"
            check.isBreak -> check.difference?.let { signed(it) }.orEmpty()
            check.difference != null -> "✓"
            else -> "Starting point"
        }
    if (wide) {
        Row(modifier = modifier) {
            Cell(check.label, TextAlign.Start)
            Cell(check.previous.shown())
            Cell(check.period.shown())
            Cell(check.expected.shown())
            Cell(if (check.missing) "Not printed" else check.printed.shown())
            Cell(verdict, color = tone?.content)
        }
    } else {
        Column(modifier = modifier) {
            Row {
                Cell(check.label, TextAlign.Start)
                Cell(if (check.missing) "Not printed" else check.printed.shown())
            }
            Row {
                Cell("${check.previous.shown()} + ${check.period.shown()} = ${check.expected.shown()}", TextAlign.Start)
                Cell(verdict, color = tone?.content)
            }
        }
    }
}

private fun Money?.shown(): String = this?.let { formatAmount(it) } ?: "—"

@Composable
private fun RowScope.Heading(
    text: String,
    align: TextAlign = TextAlign.End,
) {
    Text(
        text,
        modifier = Modifier.weight(1f),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = align,
    )
}

@Composable
private fun RowScope.Cell(
    text: String,
    align: TextAlign = TextAlign.End,
    color: Color? = null,
) {
    Text(
        text,
        modifier = Modifier.weight(1f),
        style = MaterialTheme.typography.bodyMedium.tabular(),
        color = color ?: Color.Unspecified,
        fontWeight = if (color != null) FontWeight.SemiBold else null,
        textAlign = align,
    )
}

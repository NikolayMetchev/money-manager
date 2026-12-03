package com.moneymanager.ui.screens.payslips

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.PayslipLine
import com.moneymanager.domain.model.TransferId
import com.moneymanager.reconciliation.FigureCheck
import com.moneymanager.reconciliation.P60Status
import com.moneymanager.reconciliation.Payslip
import com.moneymanager.reconciliation.TaxYearP60
import com.moneymanager.ui.util.formatAmount

/**
 * One tax year of one employment: what its P60 certifies (tax code, National Insurance details, pay, tax, loans) beside
 * what its payslips add up to, a bar and a verdict per figure, then the payslips behind it and the periods missing from them.
 */
@Composable
internal fun P60Detail(
    year: TaxYearP60,
    onOpenTransfer: (AccountId, TransferId) -> Unit,
    onOpenSource: (TransferId) -> Unit,
    onFill: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(20.dp), modifier = Modifier.fillMaxWidth().testTag("p60-detail")) {
        Header(year)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (year.p60.isEmpty()) {
                Button(onClick = onFill, modifier = Modifier.testTag("p60-fill")) { Text("Fill in P60") }
            } else {
                Button(onClick = onFill, modifier = Modifier.testTag("p60-edit")) { Text("Edit P60") }
                OutlinedButton(
                    onClick = { onOpenSource(year.p60.first().transferId) },
                    modifier = Modifier.testTag("p60-source"),
                ) { Text("Open the file") }
            }
        }
        when (year.status) {
            P60Status.NO_P60 -> {
                Explanation(
                    "No P60 for this year",
                    "Its payslips are here but no P60 is. Fill one in, started from what they add up to, or import the PDF " +
                        "with the UK P60 strategy.",
                    PayslipStatus.UNMATCHED,
                )
            }

            P60Status.NO_PAYSLIPS -> {
                Explanation(
                    "No payslips for this year",
                    "The P60 is imported, but no payslip falls in this tax year, so there is nothing to check it against.",
                    PayslipStatus.UNMATCHED,
                )
            }

            else -> {}
        }
        year.figures.forEach { FigureCard(it) }
        if (year.niBands.isNotBlank()) NiBands(year)
        if (year.payslips.isNotEmpty()) PayslipsBehind(year.payslips, onOpenTransfer)
        if (year.missing.isNotEmpty()) MissingPeriods(year)
    }
}

@Composable
private fun Header(year: TaxYearP60) {
    val tone = toneOf(year.rowStatus)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Overline("P60 · ${employerOf(year.employment)}")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                "Tax year ${taxYearLabel(year.taxYear)}",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Pill(year.statusLabel, tone, dot = true)
        }
        Text(
            listOfNotNull(
                employeeNumberOf(year.employment)?.let { "Employee #$it" },
                year.taxCode.takeIf { it.isNotBlank() }?.let { "Tax code $it" },
                year.niLetter.takeIf { it.isNotBlank() }?.let { "NI letter $it" },
                "6 Apr ${year.taxYear} – 5 Apr ${year.taxYear + 1}",
            ).joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Explanation(
    title: String,
    text: String,
    status: PayslipStatus,
) {
    val tone = toneOf(status)
    Column(
        modifier = Modifier.fillMaxWidth().background(tone.container, RoundedCornerShape(14.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = tone.content)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = tone.content)
    }
}

@Composable
private fun FigureCard(check: FigureCheck) {
    val colors = MaterialTheme.colorScheme
    val difference = check.difference
    val status =
        when {
            difference == null -> PayslipStatus.UNMATCHED
            check.agrees -> PayslipStatus.SETTLED
            else -> PayslipStatus.PROBLEM
        }
    val tone = toneOf(status)
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(colors.surfaceContainerLow, RoundedCornerShape(16.dp))
                .padding(16.dp)
                .testTag("p60-figure"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                check.figure.label,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Pill(
                when {
                    difference == null -> if (check.p60 == null) "Not on the P60" else "Not on the payslips"
                    check.agrees -> "Matches"
                    difference.isPositive() -> "${formatAmount(difference.abs())} more on the P60"
                    else -> "${formatAmount(difference.abs())} less on the P60"
                },
                tone,
                dot = true,
            )
        }
        val largest = listOfNotNull(check.p60, check.payslips).maxOfOrNull { it.abs() }
        AmountBar("P60", check.p60?.let(::formatAmount), check.p60?.let { fraction(it, largest) }, colors.primary)
        AmountBar(
            "Payslips",
            check.payslips?.let(::formatAmount),
            check.payslips?.let { fraction(it, largest) },
            colors.tertiary,
        )
    }
}

// A bar's length is geometry, not money: the amounts' display text is read as a float only to size it.
private fun fraction(
    amount: Money,
    largest: Money?,
): Float {
    val max = largest?.toDisplayValue()?.toString()?.toFloatOrNull() ?: return 0f
    if (max == 0f) return 0f
    return (
        (
            amount
                .abs()
                .toDisplayValue()
                .toString()
                .toFloatOrNull() ?: 0f
        ) / max
    ).coerceIn(0f, 1f)
}

@Composable
private fun AmountBar(
    label: String,
    amount: String?,
    share: Float?,
    color: Color,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row {
            Text(
                label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Text(amount ?: "—", style = MaterialTheme.typography.bodyMedium.tabular(), fontWeight = FontWeight.Medium)
        }
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(50)),
        ) {
            if (share != null && share > 0f) {
                Box(modifier = Modifier.fillMaxWidth(share).height(8.dp).background(color, RoundedCornerShape(50)))
            }
        }
    }
}

@Composable
private fun NiBands(year: TaxYearP60) {
    val bands = year.niBands.split('/')
    if (bands.size != 3) return
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerLow, RoundedCornerShape(16.dp))
                .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("National Insurance earnings", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        listOf(
            "Up to the lower earnings limit" to bands[0],
            "To the primary threshold" to bands[1],
            "To the upper earnings limit" to bands[2],
        ).forEach { [label, value] ->
            Row {
                Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Text("£$value", style = MaterialTheme.typography.bodyMedium.tabular())
            }
        }
    }
}

@Composable
private fun PayslipsBehind(
    payslips: List<Payslip>,
    onOpenTransfer: (AccountId, TransferId) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Overline("Payslips behind this P60 (${payslips.size})")
        payslips.sortedBy { it.payDate }.forEach { payslip ->
            val gross = payslip.lines.firstOrNull { it.line == PayslipLine.GROSS }
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = gross != null) { gross?.let { onOpenTransfer(it.targetAccountId, it.transferId) } }
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                        .testTag("p60-payslip"),
            ) {
                Text(payslip.payDate.display(), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                payslip.period?.let {
                    Text(it.toString(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    payslip.gross?.let(::formatAmount) ?: "—",
                    style = MaterialTheme.typography.bodyMedium.tabular(),
                    modifier = Modifier.padding(start = 16.dp),
                )
            }
        }
    }
}

@Composable
private fun MissingPeriods(year: TaxYearP60) {
    val tone = toneOf(PayslipStatus.PROBLEM)
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(tone.container, RoundedCornerShape(14.dp))
                .padding(16.dp)
                .testTag("p60-missing"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            "Payslips missing from this year",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = tone.content,
        )
        Text(
            year.missing.joinToString(", ") { "${it.period} (${it.expectedDate.display()})" } +
                ". A missing payslip is the likeliest reason its figures fall short of the P60; fill it in from the Payslips tab.",
            style = MaterialTheme.typography.bodyMedium,
            color = tone.content,
        )
    }
}

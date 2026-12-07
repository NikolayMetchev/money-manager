package com.moneymanager.ui.screens.payslips

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.PayslipLine
import com.moneymanager.domain.model.PayslipTransfer
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.TransferId
import com.moneymanager.reconciliation.Payslip
import com.moneymanager.reconciliation.TaxableDiscrepancy
import com.moneymanager.ui.util.formatAmount
import kotlinx.datetime.toLocalDateTime
import kotlin.math.round

/**
 * One imported payslip, laid out as a payslip reads: who paid and when, the three totals, a bar of where the gross pay
 * went, then the earnings and deductions side by side (stacked when [width] is too narrow for both) and the net pay that
 * reached the bank. Every line opens its transaction.
 */
@Composable
internal fun PayslipDetail(
    payslip: Payslip,
    width: Dp,
    onOpenTransfer: (AccountId, TransferId) -> Unit,
    onOpenSource: (TransferId) -> Unit,
    onEdit: () -> Unit,
) {
    val open: (PayslipTransfer) -> Unit = { onOpenTransfer(it.sourceAccountId, it.transferId) }
    val grossLine = payslip.lines.firstOrNull { it.line == PayslipLine.GROSS }
    val deductionColors = deductionPalette()
    // A deduction paid back into the payroll account (a tax refund) adds to the pay rather than taking from it.
    val payroll = payslip.payroll
    val [refunds, outgoing] = payslip.deductions.partition { it.targetAccountId == payroll }
    val colorOf = outgoing.withIndex().associate { [index, line] -> line.transferId to deductionColors[index % deductionColors.size] }

    Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
        Header(payslip, onOpenSource, onEdit)
        Totals(payslip, grossLine, wide = width >= TILES_IN_A_ROW_MIN_WIDTH)
        if (grossLine != null && payslip.imbalance?.isZero() == true) {
            WhereItWent(grossLine.amount, refunds, payslip.net, outgoing, colorOf)
        }
        payslip.imbalance?.takeUnless { it.isZero() }?.let { Imbalance(it) }
        payslip.taxableDiscrepancy?.let { TaxableDiscrepancyNotice(it, payslip.accumulatedGrossTaxable?.amount) }
        val earnings: @Composable (Modifier) -> Unit = { modifier ->
            LineCard(
                title = "Earnings",
                subtitle = "What the gross pay is made of",
                lines = payslip.earnings,
                total = grossLine,
                totalLabel = "Gross pay",
                totalAmount = grossLine?.amount,
                colorOf = emptyMap(),
                onOpen = open,
                modifier = modifier,
                // An earning paid elsewhere than the payroll (a salary sacrifice, into the pension) takes from the gross pay.
                negativeOf = { it.targetAccountId != payroll },
            )
        }
        val deductions: @Composable (Modifier) -> Unit = { modifier ->
            LineCard(
                title = "Deductions",
                subtitle = "Taken from the gross pay",
                lines = payslip.deductions,
                total = null,
                totalLabel = "Total deductions",
                totalAmount = deductionsTotal(payslip.deductions, payroll),
                colorOf = colorOf,
                onOpen = open,
                refundOf = { it.targetAccountId == payroll },
                noteOf = { line ->
                    if (line.targetAccountId == payroll) {
                        line.sourceAccountName.takeIf { it.isNotBlank() }?.let { "Refund from $it" } ?: "Refund"
                    } else {
                        line.targetAccountName.takeIf { it.isNotBlank() }?.let { "To $it" }
                    }
                },
                modifier = modifier,
            )
        }
        if (width >= CARDS_SIDE_BY_SIDE_MIN_WIDTH) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                earnings(Modifier.weight(1f))
                deductions(Modifier.weight(1f))
            }
        } else {
            earnings(Modifier.fillMaxWidth())
            deductions(Modifier.fillMaxWidth())
        }
        // Paid by the employer on top of the gross pay, so it is not part of any total above.
        LineCard(
            title = "Employer contributions",
            subtitle = "Paid in by the employer on top of the pay",
            lines = payslip.employerContributions,
            total = null,
            totalLabel = "Total employer contributions",
            totalAmount = payslip.employerContributions.map { it.amount }.reduceOrNull { total, amount -> total + amount },
            colorOf = emptyMap(),
            onOpen = open,
            noteOf = { line -> line.targetAccountName.takeIf { it.isNotBlank() }?.let { "To $it" } },
            modifier = Modifier.fillMaxWidth(),
        )
        // The tax year to date as the payslip prints it: shown, never counted.
        LineCard(
            title = "Running totals",
            subtitle = "Accumulated over the tax year up to this payslip",
            lines = payslip.accumulations,
            total = null,
            totalLabel = "",
            totalAmount = null,
            colorOf = emptyMap(),
            onOpen = open,
            noteOf = { null },
            modifier = Modifier.fillMaxWidth(),
        )
        NetPay(payslip, open) { payment -> onOpenTransfer(payment.targetAccountId, payment.id) }
    }
}

@Composable
private fun Header(
    payslip: Payslip,
    onOpenSource: (TransferId) -> Unit,
    onEdit: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Overline(
            listOfNotNull("Payslip", payslip.period?.toString(), payslip.period?.let { "Tax year ${it.taxYearLabel}" })
                .joinToString("  ·  "),
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            employerOf(payslip.employment),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            listOfNotNull(employeeNumberOf(payslip.employment)?.let { "Employee #$it" }, "Paid ${payslip.payDate.display()}")
                .joinToString("  ·  "),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // Wraps rather than squeezing a button out of reach on a narrow screen.
        FlowRow(
            modifier = Modifier.padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            // The net pay line may be the bank's record too; every other line came from the payslip alone.
            payslip.lines.firstOrNull { it.line != PayslipLine.NET }?.let { first ->
                FilledTonalButton(onClick = { onOpenSource(first.transferId) }, modifier = Modifier.testTag("payslip-open-source")) {
                    Text("Open payslip")
                }
            }
            OutlinedButton(onClick = onEdit, modifier = Modifier.testTag("payslip-edit")) { Text("Edit payslip…") }
        }
    }
}

/** Gross, deductions and net as three tiles, the net one the hero. */
@Composable
private fun Totals(
    payslip: Payslip,
    grossLine: PayslipTransfer?,
    wide: Boolean,
) {
    val net = payslip.net?.amount
    val deducted = deductionsTotal(payslip.deductions, payslip.payroll)
    val tiles: List<@Composable (Modifier) -> Unit> =
        listOfNotNull(
            { Tile("Gross pay", grossLine?.amount, "${payslip.earnings.size} earning" + plural(payslip.earnings.size), false, it) },
            payslip.taxable?.let { taxable ->
                val caption = if (payslip.grossTaxable != null) "what HMRC taxes" else "from the running totals"
                @Composable { modifier: Modifier -> Tile("Gross taxable", taxable, caption, false, modifier) }
            },
            { Tile("Deductions", deducted, "${payslip.deductions.size} item" + plural(payslip.deductions.size), false, it) },
            {
                Tile(
                    "Net pay",
                    net,
                    if (net != null && grossLine != null) "${percentOf(net, grossLine.amount)} of gross" else null,
                    true,
                    it,
                )
            },
        )
    if (wide) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { tiles.forEach { it(Modifier.weight(1f)) } }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { tiles.forEach { it(Modifier.fillMaxWidth()) } }
    }
}

private fun plural(count: Int) = if (count == 1) "" else "s"

@Composable
private fun Tile(
    label: String,
    amount: Money?,
    caption: String?,
    hero: Boolean,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = if (hero) colors.primaryContainer else colors.surfaceContainerLow,
        contentColor = if (hero) colors.onPrimaryContainer else colors.onSurface,
    ) {
        Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            Text(
                amount?.let { formatAmount(it) } ?: "—",
                style = MaterialTheme.typography.headlineSmall.tabular(),
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
            )
            caption?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (hero) colors.onPrimaryContainer.copy(alpha = MUTED) else colors.onSurfaceVariant,
                )
            }
        }
    }
}

private const val MUTED = 0.75f

/**
 * A bar of the gross pay split into the net pay and each deduction, with a legend. A refund paid back into the payroll
 * account is paid out again with the rest, so it joins the [gross] as the whole the shares are taken of.
 */
@Composable
private fun WhereItWent(
    gross: Money,
    refunds: List<PayslipTransfer>,
    net: PayslipTransfer?,
    outgoing: List<PayslipTransfer>,
    colorOf: Map<TransferId, Color>,
) {
    val segments =
        listOfNotNull(net?.let { Triple("Net pay", it.amount, MaterialTheme.colorScheme.primary) }) +
            outgoing.map { Triple(it.description, it.amount, colorOf.getValue(it.transferId)) }
    val whole = refunds.fold(gross) { total, refund -> total + refund.amount }
    val shown = segments.filter { share(it.second, whole) > 0f }
    if (shown.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Overline(if (refunds.isEmpty()) "Where the gross pay went" else "Where the gross pay and refunds went")
        Row(
            modifier = Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp)),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            shown.forEach { [_, amount, color] ->
                Box(Modifier.weight(share(amount, whole)).height(12.dp).background(color))
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            shown.forEach { [label, amount, color] ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Dot(color)
                    Text(label, style = MaterialTheme.typography.bodySmall)
                    Text(
                        percentOf(amount, whole),
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** Earnings or deductions: each line, then the total under a rule. */
@Composable
private fun LineCard(
    title: String,
    subtitle: String,
    lines: List<PayslipTransfer>,
    total: PayslipTransfer?,
    totalLabel: String,
    totalAmount: Money?,
    colorOf: Map<TransferId, Color>,
    onOpen: (PayslipTransfer) -> Unit,
    modifier: Modifier = Modifier,
    refundOf: (PayslipTransfer) -> Boolean = { false },
    negativeOf: (PayslipTransfer) -> Boolean = { false },
    noteOf: (PayslipTransfer) -> String? = { null },
) {
    if (lines.isEmpty() && totalAmount == null) return
    Surface(modifier = modifier, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(modifier = Modifier.padding(vertical = 8.dp)) {
            Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (lines.isEmpty()) {
                Text(
                    "None on this payslip",
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            lines.forEach { line ->
                LineRow(
                    line = line,
                    dot = colorOf[line.transferId],
                    note = noteOf(line),
                    refund = refundOf(line),
                    negative = negativeOf(line),
                    onClick = { onOpen(line) },
                )
            }
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp),
                color = MaterialTheme.colorScheme.outlineVariant,
            )
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .then(
                            if (total != null) {
                                Modifier.clickable { onOpen(total) }.testTag("payslip-line")
                            } else {
                                Modifier
                            },
                        ).padding(horizontal = 18.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(totalLabel, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                Text(
                    totalAmount?.let { formatAmount(it) } ?: "—",
                    style = MaterialTheme.typography.titleSmall.tabular(),
                    fontWeight = FontWeight.SemiBold,
                    softWrap = false,
                )
            }
        }
    }
}

/**
 * One payslip line. The description takes whatever width the amount leaves and wraps, with [note] (where the money
 * went) under it, so neither ever squeezes the amount.
 */
@Composable
private fun LineRow(
    line: PayslipTransfer,
    dot: Color?,
    note: String?,
    refund: Boolean,
    negative: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 18.dp, vertical = 8.dp)
                .testTag("payslip-line"),
        verticalAlignment = Alignment.Top,
    ) {
        if (dot != null) {
            Box(Modifier.width(16.dp).height(20.dp), contentAlignment = Alignment.CenterStart) { Dot(dot) }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(line.description, style = MaterialTheme.typography.bodyMedium)
            note?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(16.dp))
        Text(
            (if (refund) "+" else "") + formatAmount(if (negative) -line.amount else line.amount),
            style = MaterialTheme.typography.bodyMedium.tabular(),
            fontWeight = FontWeight.Medium,
            softWrap = false,
        )
    }
}

/** The net pay as it left the payroll for the bank, and whether the bank's record of it was found. */
@Composable
private fun NetPay(
    payslip: Payslip,
    onOpen: (PayslipTransfer) -> Unit,
    onOpenPayment: (Transfer) -> Unit,
) {
    val net = payslip.net
    val payment = payslip.mismatchedPayment
    val tone =
        toneOf(
            when {
                payment != null -> PayslipStatus.PROBLEM
                net != null && payslip.netMatched -> PayslipStatus.SETTLED
                else -> PayslipStatus.UNMATCHED
            },
        )
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier =
                Modifier
                    .then(if (net != null) Modifier.clickable { onOpen(net) }.testTag("payslip-line") else Modifier)
                    .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Net pay", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                net?.targetAccountName?.takeIf { it.isNotBlank() }?.let { "Paid into $it" }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Pill(
                    when {
                        net == null -> {
                            if (payment == null) {
                                "This payslip has no net pay line."
                            } else {
                                val day =
                                    payment.timestamp
                                        .toLocalDateTime(PAY_DAY_ZONE)
                                        .date
                                        .display()
                                "No net pay line; the bank received ${formatAmount(payment.amount)} on $day."
                            }
                        }

                        payment != null -> {
                            val day =
                                payment.timestamp
                                    .toLocalDateTime(PAY_DAY_ZONE)
                                    .date
                                    .display()
                            "Mismatch: the bank received ${formatAmount(payment.amount)} on $day, not this net pay."
                        }

                        payslip.netMatched -> {
                            "Matches the bank's record of the salary."
                        }

                        else -> {
                            "No bank record matched its net pay yet."
                        }
                    },
                    tone,
                    dot = true,
                    modifier = Modifier.padding(top = 6.dp).testTag("payslip-match"),
                )
                payslip.netDifference?.let { difference ->
                    Text(
                        differenceFromNetPay(difference.toDisplayValue(), formatAmount(difference.abs())).replaceFirstChar {
                            it.uppercase()
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("payslip-net-difference"),
                    )
                }
                payment?.let {
                    TextButton(onClick = { onOpenPayment(it) }, modifier = Modifier.testTag("payslip-open-payment")) {
                        Text("Open the bank's transaction")
                    }
                }
            }
            Spacer(Modifier.width(16.dp))
            Text(
                net?.amount?.let { formatAmount(it) } ?: "—",
                style = MaterialTheme.typography.headlineSmall.tabular(),
                fontWeight = FontWeight.SemiBold,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun Imbalance(imbalance: Money) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("This payslip doesn't add up", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
                "Gross pay less deductions is ${formatAmount(imbalance)} more than the net pay.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/** The taxable pay a payslip prints (or lacks) and what its running totals say it should be. */
@Composable
private fun TaxableDiscrepancyNotice(
    discrepancy: TaxableDiscrepancy,
    accumulated: Money?,
) {
    val total = accumulated?.let { formatAmount(it) } ?: "—"
    val printed = discrepancy.printed
    val message =
        if (printed != null) {
            "This payslip says ${formatAmount(printed)}, but its running total ($total) is " +
                "${formatAmount(discrepancy.fromAccumulations)} more than the previous payslip's."
        } else {
            "The running total ($total) is ${formatAmount(-discrepancy.fromAccumulations)} less than the previous payslip's."
        }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier = Modifier.fillMaxWidth().testTag("payslip-taxable-discrepancy"),
    ) {
        Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                "The taxable pay doesn't match the running totals",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(message, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** What the deductions take from the gross pay: refunds paid back into the [payroll] count against it. */
private fun deductionsTotal(
    deductions: List<PayslipTransfer>,
    payroll: AccountId?,
): Money? =
    deductions
        .map { if (it.targetAccountId == payroll) -it.amount else it.amount }
        .reduceOrNull { total, amount -> total + amount }

/**
 * The share of [whole] that [part] is, for drawing only: a bar's weight and a rounded percentage, never an amount, so a
 * float's rounding can't reach a figure anyone relies on.
 */
private fun share(
    part: Money,
    whole: Money,
): Float {
    val total = whole.toDisplayValue().toString().toFloat()
    return if (total <= 0f) 0f else part.toDisplayValue().toString().toFloat() / total
}

private fun percentOf(
    part: Money,
    whole: Money,
): String = "${round(share(part, whole) * PERCENT).toInt()}%"

private const val PERCENT = 100f

/** Shades of one hue that tell deductions apart in the bar and beside their lines, from the theme so they suit light and dark. */
@Composable
private fun deductionPalette(): List<Color> {
    val base = MaterialTheme.colorScheme.tertiary
    return DEDUCTION_SHADES.map { base.copy(alpha = it) }
}

private val DEDUCTION_SHADES = listOf(1f, 0.72f, 0.5f, 0.34f, 0.22f)

// Narrower than this, a six-figure amount no longer fits a third of the width.
private val TILES_IN_A_ROW_MIN_WIDTH = 640.dp
private val CARDS_SIDE_BY_SIDE_MIN_WIDTH = 680.dp

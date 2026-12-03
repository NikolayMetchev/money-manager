package com.moneymanager.ui.screens.payslips

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.TransferId
import com.moneymanager.reconciliation.MissingPayslip
import com.moneymanager.reconciliation.Payslip
import com.moneymanager.ui.util.formatAmount

/** A tax period with no payslip: when it would have been paid, and the payslip it can be filled in from. */
@Composable
internal fun MissingDetail(
    missing: MissingPayslip,
    onFillIn: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Overline("Missing payslip  ·  Tax year ${missing.period.taxYearLabel}", color = MaterialTheme.colorScheme.error)
            Text(missing.period.toString(), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Text(
                listOfNotNull(
                    employerOf(missing.employment),
                    employeeNumberOf(missing.employment)?.let { "Employee #$it" },
                    "Due about ${missing.expectedDate.display()}",
                ).joinToString("  ·  "),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Explanation(
            "The payslips either side of this period are here, but this one isn't. Import its PDF if you have it, or " +
                "fill it in from the payslip before it and correct whatever changed.",
        )
        Basis(missing.basis)
        Button(onClick = onFillIn, modifier = Modifier.testTag("payslip-fill-in")) { Text("Fill in payslip…") }
    }
}

/** A payment out of the employer that no payslip's net pay explains. */
@Composable
internal fun SalaryPaymentDetail(
    transfer: Transfer,
    paidOn: String,
    fillIn: MissingPayslip?,
    onOpenTransfer: (AccountId, TransferId) -> Unit,
    onFillIn: (() -> Unit)?,
) {
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Overline("Salary payment with no payslip", color = MaterialTheme.colorScheme.error)
            Text(
                formatAmount(transfer.amount),
                style = MaterialTheme.typography.headlineMedium.tabular(),
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                listOfNotNull(transfer.description.takeIf { it.isNotBlank() }, "Paid $paidOn", fillIn?.period?.toString())
                    .joinToString("  ·  "),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Explanation(
            "The employer paid this, but no payslip's net pay matches it. Import its payslip, or fill one in: it starts " +
                "from the nearest payslip, and the form shows what the bank received so you can make the two agree.",
        )
        fillIn?.let { Basis(it.basis) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            onFillIn?.let { Button(onClick = it, modifier = Modifier.testTag("payslip-fill-in")) { Text("Fill in payslip…") } }
            OutlinedButton(onClick = { onOpenTransfer(transfer.targetAccountId, transfer.id) }) { Text("Open transaction") }
        }
    }
}

@Composable
private fun Explanation(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** The payslip a filled-in one starts from. */
@Composable
private fun Basis(basis: Payslip) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Overline("Starts from")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        listOfNotNull(basis.period?.toString(), "paid ${basis.payDate.display()}").joinToString("  ·  "),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        "${basis.earnings.size} earning${if (basis.earnings.size == 1) "" else "s"}, " +
                            "${basis.deductions.size} deduction${if (basis.deductions.size == 1) "" else "s"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(16.dp))
                basis.net?.let {
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            formatAmount(it.amount),
                            style = MaterialTheme.typography.titleMedium.tabular(),
                            fontWeight = FontWeight.SemiBold,
                            softWrap = false,
                        )
                        Text("net pay", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

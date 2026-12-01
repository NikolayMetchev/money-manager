package com.moneymanager.ui.screens.payslips

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.moneymanager.builtin.UkPayslipStrategies.ManualPayslip
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.PayslipLine
import com.moneymanager.domain.model.PayslipTransfer
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.repository.TransactionReadRepository
import com.moneymanager.presenter.error.rememberFlowAsStateWithSchemaErrorHandling
import com.moneymanager.reconciliation.EmploymentPayslips
import com.moneymanager.reconciliation.MissingPayslip
import com.moneymanager.reconciliation.Payslip
import com.moneymanager.reconciliation.fillInOn
import com.moneymanager.reconciliation.planPayslips
import com.moneymanager.ui.foundation.rememberPersistedState
import com.moneymanager.ui.util.formatAmount
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.builtins.serializer

/** What the payslip list is showing, by the key it is selected and remembered by. */
private sealed interface PayslipEntry {
    val key: String

    data class Imported(
        val payslip: Payslip,
    ) : PayslipEntry {
        override val key = "${payslip.employment}|${payslip.payDate}"
    }

    data class Missing(
        val missing: MissingPayslip,
    ) : PayslipEntry {
        override val key = "${missing.employment}|missing|${missing.period.taxYear}|${missing.period}"
    }

    data class SalaryPayment(
        val employment: String,
        val transfer: Transfer,
        val fillIn: MissingPayslip?,
    ) : PayslipEntry {
        override val key = "$employment|payment|${transfer.id.id}"
    }
}

/**
 * Every payslip imported (any transfer with the `payslip` attribute), per employment, with what needs a person: a
 * tax period missing between two payslips (which can be filled in from the payslip before it), a salary payment from
 * the employer that no payslip's net pay explains, and net pay that no bank record matched.
 *
 * Each line of a payslip opens its transaction, and the payslip opens the file it came from. [onEdit] replaces an imported
 * payslip with the one a person edited it into.
 */
@Composable
fun PayslipsScreen(
    transactionRepository: TransactionReadRepository,
    onOpenTransfer: (AccountId, TransferId) -> Unit,
    onOpenSource: (TransferId) -> Unit,
    onFillIn: suspend (ManualPayslip) -> Unit,
    onEdit: suspend (Payslip, ManualPayslip) -> Unit = { _, _ -> },
) {
    val plan by rememberFlowAsStateWithSchemaErrorHandling(initial = null) { payslipPlan(transactionRepository) }
    // Kept above the list, which empties while the only payslip is replaced, so the form and its save stay put.
    var filling by remember { mutableStateOf<Filling?>(null) }
    val loaded = plan
    if (loaded != null && loaded.isEmpty()) {
        Text(
            "No payslips yet. Import a payslip PDF with a payslip strategy (UK Payslips) to see it here.",
            modifier = Modifier.padding(16.dp).testTag("payslips-empty"),
        )
    } else if (loaded != null) {
        PayslipBrowser(loaded, onOpenTransfer, onOpenSource) { filling = it }
    }
    filling?.let { current ->
        FillInPayslipDialog(
            draft = current.draft,
            paid = current.paid,
            editing = current.replacing != null,
            onDismiss = { filling = null },
            onSave = { payslip ->
                current.replacing?.let { onEdit(it, payslip) } ?: onFillIn(payslip)
                filling = null
            },
        )
    }
}

@Composable
private fun PayslipBrowser(
    loaded: List<EmploymentPayslips>,
    onOpenTransfer: (AccountId, TransferId) -> Unit,
    onOpenSource: (TransferId) -> Unit,
    onFill: (Filling) -> Unit,
) {
    val entries = loaded.flatMap { it.entries() }
    var selectedKey by rememberPersistedState(
        "imports.payslips.selected",
        String.serializer(),
        restore = { key -> if (entries.any { it.key == key }) key else entries.first().key },
    ) { entries.first().key }
    val selected = entries.firstOrNull { it.key == selectedKey } ?: entries.first()
    val expanded = remember { mutableStateMapOf<String, Boolean>() }

    val list: @Composable (Modifier) -> Unit = { modifier ->
        LazyColumn(modifier = modifier.padding(8.dp).testTag("payslips-list")) {
            loaded.forEach { employment -> employmentBranch(employment, expanded, selected.key) { selectedKey = it } }
        }
    }
    val detail: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier = modifier.padding(16.dp)) {
            when (selected) {
                is PayslipEntry.Imported -> {
                    PayslipDetail(selected.payslip, onOpenTransfer, onOpenSource) {
                        draftOf(selected.payslip)?.let { onFill(Filling(it, replacing = selected.payslip)) }
                    }
                }

                is PayslipEntry.Missing -> {
                    MissingDetail(selected.missing) { onFill(Filling(draftFrom(selected.missing))) }
                }

                is PayslipEntry.SalaryPayment -> {
                    SalaryPaymentDetail(
                        selected.transfer,
                        onOpenTransfer,
                        selected.fillIn?.let { fillIn -> { onFill(Filling(draftFrom(fillIn), paid = selected.transfer.amount)) } },
                    )
                }
            }
        }
    }
    // Side by side the list takes 340dp, which on a phone would leave the detail too narrow for its buttons.
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        if (maxWidth < SIDE_BY_SIDE_MIN_WIDTH) {
            Column(modifier = Modifier.fillMaxSize()) {
                list(Modifier.fillMaxWidth().weight(NARROW_LIST_WEIGHT))
                detail(Modifier.fillMaxWidth().weight(1f - NARROW_LIST_WEIGHT))
            }
        } else {
            Row(modifier = Modifier.fillMaxSize()) {
                list(Modifier.width(LIST_WIDTH).fillMaxHeight())
                detail(Modifier.fillMaxSize())
            }
        }
    }
}

private val LIST_WIDTH = 340.dp
private val SIDE_BY_SIDE_MIN_WIDTH = 600.dp
private const val NARROW_LIST_WEIGHT = 0.4f

/**
 * The payslip the form is open on: [draft] to start from, what the bank received when it is filled in for a salary
 * payment, and the imported payslip it replaces when it edits one.
 */
private data class Filling(
    val draft: ManualPayslip,
    val paid: Money? = null,
    val replacing: Payslip? = null,
)

/** The payslip transfers, planned, and the salary payments out of every employer a payslip names. */
private fun payslipPlan(transactionRepository: TransactionReadRepository): Flow<List<EmploymentPayslips>> =
    flow {
        transactionRepository.getPayslipTransfers().collect { transfers ->
            val grossLines = transfers.filter { it.line == PayslipLine.GROSS }
            val employers = grossLines.mapTo(mutableSetOf()) { it.sourceAccountId }
            val payrolls = grossLines.mapTo(mutableSetOf()) { it.targetAccountId }
            val salaryPayments =
                employers.flatMap { employer ->
                    transactionRepository
                        .getTransactionsByAccount(employer)
                        .first()
                        .filter { it.sourceAccountId == employer && it.targetAccountId !in payrolls }
                }
            emit(planPayslips(transfers, salaryPayments))
        }
    }

private fun EmploymentPayslips.entries(): List<PayslipEntry> =
    payslips.map { PayslipEntry.Imported(it) } +
        missing.map { PayslipEntry.Missing(it) } +
        unmatchedSalaryPayments.map { salaryPaymentEntry(it) }

// A salary payment is filled in as the payslip of its own pay day.
private fun EmploymentPayslips.salaryPaymentEntry(transfer: Transfer) =
    PayslipEntry.SalaryPayment(employment, transfer, fillInOn(transfer.timestamp.toLocalDateTime(PAY_DAY_ZONE).date))

private val PAY_DAY_ZONE = TimeZone.of("Europe/London")

private fun LazyListScope.employmentBranch(
    employment: EmploymentPayslips,
    expanded: MutableMap<String, Boolean>,
    selectedKey: String,
    onSelect: (String) -> Unit,
) {
    val open = expanded[employment.employment] ?: true
    item(key = "employment|${employment.employment}") {
        val attention = employment.needsAttention
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clickable { expanded[employment.employment] = !open }
                    .padding(vertical = 6.dp)
                    .testTag("payslip-employment"),
        ) {
            Text(if (open) "▾" else "▸", modifier = Modifier.width(20.dp))
            Text(
                "${employment.employment} (${employment.payslips.size})" + if (attention > 0) " · $attention to check" else "",
                fontWeight = FontWeight.Bold,
            )
        }
    }
    if (!open) return
    // Newest first, with each missing period where it falls.
    val rows =
        (
            employment.payslips.map { it.payDate to PayslipEntry.Imported(it) } +
                employment.missing.map { it.expectedDate to PayslipEntry.Missing(it) } +
                employment.unmatchedSalaryPayments.map {
                    it.timestamp.toString().take(DATE_LENGTH) to employment.salaryPaymentEntry(it)
                }
        ).sortedByDescending { it.first.toString() }.map { it.second }
    items(rows, key = { it.key }) { entry ->
        PayslipRow(entry, chosen = entry.key == selectedKey) { onSelect(entry.key) }
    }
}

private const val DATE_LENGTH = 10

@Composable
private fun PayslipRow(
    entry: PayslipEntry,
    chosen: Boolean,
    onClick: () -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(if (chosen) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                .clickable(onClick = onClick)
                .padding(start = 20.dp, end = 8.dp, top = 4.dp, bottom = 4.dp)
                .testTag("payslip-row"),
    ) {
        when (entry) {
            is PayslipEntry.Imported -> {
                val payslip = entry.payslip
                Text("${payslip.payDate}  ${payslip.period ?: ""}", fontWeight = FontWeight.SemiBold)
                Text(
                    listOfNotNull(
                        payslip.net?.let { "Net ${formatAmount(it.amount)}" },
                        if (payslip.net != null && !payslip.netMatched) "not matched to a bank record" else null,
                        payslip.imbalance?.takeUnless { it.isZero() }?.let { "doesn't add up by ${formatAmount(it)}" },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color =
                        if (payslip.netMatched && payslip.imbalance?.isZero() != false) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                )
            }

            is PayslipEntry.Missing -> {
                Text("${entry.missing.expectedDate}  ${entry.missing.period}", fontWeight = FontWeight.SemiBold)
                Text("Missing payslip", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }

            is PayslipEntry.SalaryPayment -> {
                Text(
                    entry.transfer.timestamp
                        .toString()
                        .take(DATE_LENGTH),
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "Salary payment ${formatAmount(entry.transfer.amount)} with no payslip",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun PayslipDetail(
    payslip: Payslip,
    onOpenTransfer: (AccountId, TransferId) -> Unit,
    onOpenSource: (TransferId) -> Unit,
    onEdit: () -> Unit,
) {
    Text("${payslip.employment} — ${payslip.payDate}", style = MaterialTheme.typography.titleMedium)
    // Wraps rather than squeezing a button out of reach on a narrow screen.
    FlowRow(itemVerticalAlignment = Alignment.CenterVertically) {
        Text(payslip.period?.toString().orEmpty(), modifier = Modifier.padding(end = 16.dp))
        // The net pay line may be the bank's record too; every other line came from the payslip alone.
        payslip.lines.firstOrNull { it.line != PayslipLine.NET }?.let { first ->
            TextButton(onClick = { onOpenSource(first.transferId) }, modifier = Modifier.testTag("payslip-open-source")) {
                Text("Open payslip")
            }
        }
        if (payslip.period != null) {
            TextButton(onClick = onEdit, modifier = Modifier.testTag("payslip-edit")) { Text("Edit payslip…") }
        }
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        section("Earnings (a breakdown of the gross pay)", payslip.earnings, onOpenTransfer)
        section("Gross pay", listOfNotNull(payslip.lines.firstOrNull { it.line == PayslipLine.GROSS }), onOpenTransfer)
        section("Deductions", payslip.deductions, onOpenTransfer)
        section("Net pay", listOfNotNull(payslip.net), onOpenTransfer)
        item {
            Spacer(Modifier.padding(4.dp))
            Text(
                when {
                    payslip.net == null -> "This payslip has no net pay line."
                    payslip.netMatched -> "Its net pay matches the bank's record of the salary."
                    else -> "No bank record matched its net pay yet."
                },
                modifier = Modifier.testTag("payslip-match"),
            )
            payslip.imbalance?.takeUnless { it.isZero() }?.let {
                Text("Gross pay less deductions is ${formatAmount(it)} more than the net pay.", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

private fun LazyListScope.section(
    title: String,
    lines: List<PayslipTransfer>,
    onOpenTransfer: (AccountId, TransferId) -> Unit,
) {
    if (lines.isEmpty()) return
    item(key = title) {
        Text(title, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
        HorizontalDivider()
    }
    items(lines, key = { "$title|${it.transferId.id}" }) { line ->
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clickable { onOpenTransfer(line.sourceAccountId, line.transferId) }
                    .padding(vertical = 4.dp)
                    .testTag("payslip-line"),
        ) {
            Text(line.description, modifier = Modifier.weight(1f))
            Text(
                "${line.sourceAccountName} → ${line.targetAccountName}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
            Text(formatAmount(line.amount))
        }
    }
}

@Composable
private fun MissingDetail(
    missing: MissingPayslip,
    onFillIn: () -> Unit,
) {
    Text("${missing.employment} — ${missing.period} missing", style = MaterialTheme.typography.titleMedium)
    Text(
        "The payslip before it is ${missing.basis.period} on ${missing.basis.payDate}, and a later one follows; " +
            "this period's would be paid about ${missing.expectedDate}. Import its PDF if you have it, or fill it in " +
            "from the payslip before it.",
        modifier = Modifier.padding(vertical = 8.dp),
    )
    TextButton(onClick = onFillIn, modifier = Modifier.testTag("payslip-fill-in")) { Text("Fill in payslip…") }
}

@Composable
private fun SalaryPaymentDetail(
    transfer: Transfer,
    onOpenTransfer: (AccountId, TransferId) -> Unit,
    onFillIn: (() -> Unit)?,
) {
    Text("Salary payment with no payslip", style = MaterialTheme.typography.titleMedium)
    Text(
        "${transfer.description}: ${formatAmount(transfer.amount)} on ${transfer.timestamp.toString().take(DATE_LENGTH)}. " +
            "No payslip's net pay matched it: import or fill in its payslip.",
        modifier = Modifier.padding(vertical = 8.dp),
    )
    TextButton(onClick = { onOpenTransfer(transfer.targetAccountId, transfer.id) }) { Text("Open transaction") }
    onFillIn?.let { TextButton(onClick = it, modifier = Modifier.testTag("payslip-fill-in")) { Text("Fill in payslip…") } }
}

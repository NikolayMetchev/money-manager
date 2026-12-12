package com.moneymanager.ui.screens.payslips

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.moneymanager.builtin.UkPayslipStrategies.ManualPayslip
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.PayslipLine
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.repository.TransactionReadRepository
import com.moneymanager.presenter.error.rememberFlowAsStateWithSchemaErrorHandling
import com.moneymanager.reconciliation.EmploymentPayslips
import com.moneymanager.reconciliation.MissingPayslip
import com.moneymanager.reconciliation.Payslip
import com.moneymanager.reconciliation.periodOf
import com.moneymanager.reconciliation.planPayslips
import com.moneymanager.ui.foundation.rememberPersistedState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.serializer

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
    pdfOf: suspend (Payslip) -> PdfEditTarget? = { null },
    manualEntry: @Composable (PdfEditTarget, ManualEntryInitial, () -> Unit) -> Unit = { _, _, _ -> },
) {
    val plan by rememberFlowAsStateWithSchemaErrorHandling(initial = null) { payslipPlan(transactionRepository) }
    // Kept above the list, which empties while the only payslip is replaced, so the form and its save stay put.
    var filling by remember { mutableStateOf<Filling?>(null) }
    var pdfEdit by remember { mutableStateOf<Pair<PdfEditTarget, Filling>?>(null) }
    val scope = rememberCoroutineScope()
    val loaded = plan
    if (loaded != null && loaded.isEmpty()) {
        NoPayslips()
    } else if (loaded != null) {
        PayslipBrowser(loaded, onOpenTransfer, onOpenSource) { chosen ->
            val replacing = chosen.replacing
            if (replacing == null) {
                filling = chosen
            } else {
                // An imported payslip read from a real PDF is edited beside that PDF, in place.
                scope.launch {
                    val target = pdfOf(replacing)
                    if (target == null) filling = chosen else pdfEdit = target to chosen
                }
            }
        }
    }
    pdfEdit?.let { [target, chosen] ->
        manualEntry(target, ManualEntryInitial(payslip = chosen.draft, paid = chosen.paid, savedPayslip = chosen.saved)) { pdfEdit = null }
    }
    filling?.let { current ->
        FillInPayslipDialog(
            draft = current.draft,
            paid = current.paid,
            editing = current.replacing != null,
            saved = current.saved,
            onDismiss = { filling = null },
            onSave = { payslip ->
                current.replacing?.let { onEdit(it, payslip) } ?: onFillIn(payslip)
                filling = null
            },
        )
    }
}

@Composable
private fun NoPayslips() {
    Box(modifier = Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier.widthIn(max = 420.dp).testTag("payslips-empty"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("No payslips yet", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(
                "Import a payslip PDF with a payslip strategy (UK Payslips) to see it here.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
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
        PAYSLIP_SELECTION_KEY,
        String.serializer(),
        restore = { key ->
            if (entries.any { it.key == key } || loaded.any { plan -> plan.yearTotals().any { it.key == key } }) {
                key
            } else {
                newest(entries).key
            }
        },
    ) { newest(entries).key }
    val selected = entries.firstOrNull { it.key == selectedKey } ?: entries.first()
    val totals = loaded.flatMap { it.yearTotals() }.firstOrNull { it.key == selectedKey }
    val shownKey = totals?.key ?: selected.key
    val expanded = remember { mutableStateMapOf<String, Boolean>() }

    // What needs checking is what a person comes here for, so matched payslips start folded away.
    var toCheckOnly by rememberPersistedState("imports.payslips.toCheckOnly", Boolean.serializer()) { true }
    val toCheck = loaded.sumOf { it.needsAttention }

    val list: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainerLowest)) {
            ListFilter(
                toCheckOnly = toCheckOnly,
                toCheck = toCheck,
                onChange = { toCheckOnly = it },
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp),
            )
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f).testTag("payslips-list"),
                contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 16.dp),
            ) {
                if (toCheckOnly && toCheck == 0) item(key = "all-clear") { AllClear() }
                loaded.forEach { employment ->
                    employmentBranch(employment, expanded, toCheckOnly, shownKey) { selectedKey = it }
                }
            }
        }
    }
    val detail: @Composable (Modifier) -> Unit = { modifier ->
        BoxWithConstraints(modifier = modifier) {
            val width = minOf(maxWidth, DETAIL_MAX_WIDTH) - DETAIL_PADDING * 2
            // Its own scroll per entry, so opening another payslip starts at its top.
            key(shownKey) {
                Box(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Box(
                        modifier =
                            Modifier
                                .widthIn(
                                    max = DETAIL_MAX_WIDTH,
                                ).fillMaxWidth()
                                .padding(horizontal = DETAIL_PADDING, vertical = 24.dp),
                    ) {
                        if (totals != null) {
                            RunningTotalsGrid(
                                totals,
                                onSelect = { selectedKey = it },
                                onFillMissing = { onFill(editing(it, loaded, fillMissing = true)) },
                                onFillGap = { gap -> fillingFor(gap, loaded)?.let(onFill) },
                            )
                        } else {
                            Detail(selected, loaded, width, onOpenTransfer, onOpenSource, onFill) { selectedKey = it }
                        }
                    }
                }
            }
        }
    }
    // Side by side the list takes 320dp, which on a phone would leave the detail too narrow for its buttons.
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        if (maxWidth < SIDE_BY_SIDE_MIN_WIDTH) {
            Column(modifier = Modifier.fillMaxSize()) {
                list(Modifier.fillMaxWidth().weight(NARROW_LIST_WEIGHT))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                detail(Modifier.fillMaxWidth().weight(1f - NARROW_LIST_WEIGHT))
            }
        } else {
            Row(modifier = Modifier.fillMaxSize()) {
                list(Modifier.width(LIST_WIDTH).fillMaxHeight())
                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                detail(Modifier.weight(1f).fillMaxHeight())
            }
        }
    }
}

/** Shown over the list when the filter is on and there is nothing to check. */
@Composable
private fun AllClear() {
    val tone = toneOf(PayslipStatus.SETTLED)
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 8.dp, top = 8.dp)
                .background(tone.container, RoundedCornerShape(12.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp)
                .testTag("payslips-all-clear"),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("✓", style = MaterialTheme.typography.titleMedium, color = tone.content)
        Column {
            Text("Nothing to check", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = tone.content)
            Text(
                "Every payslip is here and its net pay matched.",
                style = MaterialTheme.typography.bodySmall,
                color = tone.content,
            )
        }
    }
}

@Composable
private fun Detail(
    selected: PayslipEntry,
    loaded: List<EmploymentPayslips>,
    width: Dp,
    onOpenTransfer: (AccountId, TransferId) -> Unit,
    onOpenSource: (TransferId) -> Unit,
    onFill: (Filling) -> Unit,
    onSelect: (String) -> Unit,
) {
    when (selected) {
        is PayslipEntry.Imported -> {
            val showMissing: (MissingPayslip) -> Unit = { gap ->
                onSelect(loaded.first { it.employment == gap.employment }.entryFor(gap).key)
            }
            PayslipDetail(selected.payslip, width, onOpenTransfer, onOpenSource, showMissing) {
                onFill(editing(selected.payslip, loaded))
            }
        }

        is PayslipEntry.Missing -> {
            val plan = loaded.first { it.employment == selected.missing.employment }
            MissingDetail(selected.missing) { onFill(Filling(draftFrom(selected.missing, plan))) }
        }

        is PayslipEntry.SalaryPayment -> {
            SalaryPaymentDetail(
                transfer = selected.transfer,
                paidOn = selected.date.display(),
                fillIn = selected.fillIn,
                onOpenTransfer = onOpenTransfer,
                onFillIn =
                    selected.fillIn?.let { fillIn ->
                        {
                            val plan = loaded.first { it.employment == selected.employment }
                            onFill(Filling(draftFrom(fillIn, plan), paid = selected.transfer.amount))
                        }
                    },
            )
        }
    }
}

private val LIST_WIDTH = 320.dp
private val SIDE_BY_SIDE_MIN_WIDTH = 600.dp
private val DETAIL_MAX_WIDTH = 920.dp
private val DETAIL_PADDING = 28.dp
private const val NARROW_LIST_WEIGHT = 0.4f

/**
 * The payslip the form is open on: [draft] to start from, what the bank received when it is filled in for a salary
 * payment, and the imported payslip it replaces when it edits one, with that payslip as [saved] (its fields as it is
 * saved, so the form shows what changed).
 */
private data class Filling(
    val draft: ManualPayslip,
    val paid: Money? = null,
    val replacing: Payslip? = null,
    val saved: ManualPayslip? = null,
)

// The form open on [payslip] as it was read, to replace it; with [fillMissing], every running total it lacks filled in as
// what it should be, where anything says.
private fun editing(
    payslip: Payslip,
    loaded: List<EmploymentPayslips>,
    fillMissing: Boolean = false,
): Filling {
    val period = loaded.first { it.employment == payslip.employment }.periodOf(payslip)
    val saved = draftOf(payslip, period)
    val draft =
        if (fillMissing) {
            payslip.runningTotals
                .filter { it.missing }
                .fold(saved) { draft, check -> check.expected?.let { draft.withRunningTotal(check.label, it.toDisplayValue()) } ?: draft }
        } else {
            saved
        }
    return Filling(draft, paid = payslip.mismatchedPayment?.amount, replacing = payslip, saved = saved)
}

// The form open on the payslip skipped at [gap]: from the payslip before it, or for the salary payment the bank made then.
// Null where a payslip with no period stands for it, as that is edited as itself.
private fun fillingFor(
    gap: MissingPayslip,
    loaded: List<EmploymentPayslips>,
): Filling? {
    val plan = loaded.first { it.employment == gap.employment }
    return when (val entry = plan.entryFor(gap)) {
        is PayslipEntry.Missing -> Filling(draftFrom(entry.missing, plan))
        is PayslipEntry.SalaryPayment -> entry.fillIn?.let { Filling(draftFrom(it, plan), paid = entry.transfer.amount) }
        is PayslipEntry.Imported -> null
    }
}

/** The payslip transfers, planned, and the salary payments out of every employer a payslip names. */
internal fun payslipPlan(transactionRepository: TransactionReadRepository): Flow<List<EmploymentPayslips>> =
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

/** The latest payslip imported, which is what a person usually comes to see; else whatever is listed first. */
private fun newest(entries: List<PayslipEntry>): PayslipEntry =
    entries.filterIsInstance<PayslipEntry.Imported>().maxByOrNull { it.date } ?: entries.first()

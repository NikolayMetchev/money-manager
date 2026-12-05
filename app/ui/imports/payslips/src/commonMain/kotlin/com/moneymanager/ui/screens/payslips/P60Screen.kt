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
import androidx.compose.ui.unit.dp
import com.moneymanager.builtin.UkP60Strategies.ManualP60
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.repository.TransactionReadRepository
import com.moneymanager.presenter.error.rememberFlowAsStateWithSchemaErrorHandling
import com.moneymanager.reconciliation.EmploymentP60s
import com.moneymanager.reconciliation.P60Figure
import com.moneymanager.reconciliation.TaxYearP60
import com.moneymanager.reconciliation.planP60s
import com.moneymanager.ui.foundation.rememberPersistedState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.serializer

/**
 * Every P60 imported (any transfer with the `p60` attribute), per employment and tax year, checked against the payslips
 * paid in that year: pay, tax, National Insurance and loans, each the P60's figure beside what the payslips add up to.
 *
 * A year with payslips and no P60 can be filled in from them, and an imported P60 edited: [onFillIn] books a typed P60 and
 * [onEdit] replaces an imported one with the one a person edited it into.
 */
@Composable
fun P60Screen(
    transactionRepository: TransactionReadRepository,
    onOpenTransfer: (AccountId, TransferId) -> Unit,
    onOpenSource: (TransferId) -> Unit,
    onFillIn: suspend (ManualP60) -> Unit,
    onEdit: suspend (TaxYearP60, ManualP60) -> Unit = { _, _ -> },
    pdfOf: suspend (TaxYearP60) -> PdfEditTarget? = { null },
    manualEntry: @Composable (PdfEditTarget, ManualEntryInitial, () -> Unit) -> Unit = { _, _, _ -> },
) {
    val plan by rememberFlowAsStateWithSchemaErrorHandling(initial = null) { p60Plan(transactionRepository) }
    // Kept above the list, which empties while the only P60 is replaced, so the form and its save stay put.
    var filling by remember { mutableStateOf<P60Filling?>(null) }
    var pdfEdit by remember { mutableStateOf<Pair<PdfEditTarget, ManualP60>?>(null) }
    val scope = rememberCoroutineScope()
    val loaded = plan
    if (loaded != null && loaded.isEmpty()) {
        NoP60s()
    } else if (loaded != null) {
        P60Browser(loaded, onOpenTransfer, onOpenSource) { chosen ->
            val replacing = chosen.replacing
            if (replacing == null) {
                filling = chosen
            } else {
                // An imported P60 read from a real PDF is edited beside that PDF, in place.
                scope.launch {
                    val target = pdfOf(replacing)
                    if (target == null) filling = chosen else pdfEdit = target to chosen.draft
                }
            }
        }
    }
    pdfEdit?.let { [target, draft] -> manualEntry(target, ManualEntryInitial(p60 = draft)) { pdfEdit = null } }
    filling?.let { current ->
        FillInP60Dialog(
            draft = current.draft,
            payslips = current.payslips,
            editing = current.replacing != null,
            onDismiss = { filling = null },
            onSave = { p60 ->
                current.replacing?.let { onEdit(it, p60) } ?: onFillIn(p60)
                filling = null
            },
        )
    }
}

/** The form's start: [draft], what the year's payslips add up to, and the imported P60 it replaces when it edits one. */
private data class P60Filling(
    val draft: ManualP60,
    val payslips: Map<P60Figure, Money>,
    val replacing: TaxYearP60? = null,
)

@Composable
private fun NoP60s() {
    Box(modifier = Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier.widthIn(max = 420.dp).testTag("p60-empty"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("No P60s yet", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(
                "Import a P60 PDF with the UK P60 strategy to see it here, checked against your payslips.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun P60Browser(
    loaded: List<EmploymentP60s>,
    onOpenTransfer: (AccountId, TransferId) -> Unit,
    onOpenSource: (TransferId) -> Unit,
    onFill: (P60Filling) -> Unit,
) {
    val years = loaded.flatMap { it.years }
    var selectedKey by rememberPersistedState(
        "imports.p60.selected",
        String.serializer(),
        restore = { saved -> if (years.any { it.selectionKey == saved }) saved else newest(years).selectionKey },
    ) { newest(years).selectionKey }
    val selected = years.firstOrNull { it.selectionKey == selectedKey } ?: years.first()
    val expanded = remember { mutableStateMapOf<String, Boolean>() }
    var toCheckOnly by rememberPersistedState("imports.p60.toCheckOnly", Boolean.serializer()) { true }
    val toCheck = loaded.sumOf { it.needsAttention }

    val list: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainerLowest)) {
            ListFilter(
                toCheckOnly = toCheckOnly,
                toCheck = toCheck,
                onChange = { toCheckOnly = it },
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp),
                tagPrefix = "p60",
            )
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f).testTag("p60-list"),
                contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 16.dp),
            ) {
                if (toCheckOnly && toCheck == 0) item(key = "all-clear") { P60AllClear() }
                loaded.forEach { employment -> p60Branch(employment, expanded, toCheckOnly, selected.selectionKey) { selectedKey = it } }
            }
        }
    }
    val detail: @Composable (Modifier) -> Unit = { modifier ->
        // Its own scroll per tax year, so opening another starts at its top.
        key(selected.selectionKey) {
            Box(modifier = modifier.verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
                Box(
                    modifier =
                        Modifier
                            .widthIn(max = DETAIL_MAX_WIDTH)
                            .fillMaxWidth()
                            .padding(horizontal = DETAIL_PADDING, vertical = 24.dp),
                ) {
                    P60Detail(selected, onOpenTransfer, onOpenSource) {
                        val payslips = selected.figures.mapNotNull { check -> check.payslips?.let { check.figure to it } }.toMap()
                        val draft = draftOf(selected) ?: draftFrom(selected.suggested())
                        onFill(P60Filling(draft, payslips, replacing = selected.takeIf { it.p60.isNotEmpty() }))
                    }
                }
            }
        }
    }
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

@Composable
private fun P60AllClear() {
    val tone = toneOf(PayslipStatus.SETTLED)
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 8.dp, top = 8.dp)
                .background(tone.container, RoundedCornerShape(12.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp)
                .testTag("p60-all-clear"),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("✓", style = MaterialTheme.typography.titleMedium, color = tone.content)
        Column {
            Text("Nothing to check", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = tone.content)
            Text("Every P60 matches its payslips.", style = MaterialTheme.typography.bodySmall, color = tone.content)
        }
    }
}

private val LIST_WIDTH = 320.dp
private val SIDE_BY_SIDE_MIN_WIDTH = 600.dp
private val DETAIL_MAX_WIDTH = 920.dp
private val DETAIL_PADDING = 28.dp
private const val NARROW_LIST_WEIGHT = 0.4f

/** The P60s' plan: the P60 transfers checked against the payslip plan, which refreshes with either. */
internal fun p60Plan(transactionRepository: TransactionReadRepository): Flow<List<EmploymentP60s>> =
    combine(transactionRepository.getP60Transfers(), payslipPlan(transactionRepository)) { p60, payslips -> planP60s(p60, payslips) }

/** The latest tax year with a P60, which is what a person usually comes to see; else the latest listed. */
private fun newest(years: List<TaxYearP60>): TaxYearP60 =
    years.filter { it.p60.isNotEmpty() }.maxByOrNull { it.taxYear } ?: years.maxBy { it.taxYear }

package com.moneymanager.ui.screens.reconciliation

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.TradeId
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.reconciliation.IGNORED_IN_RECONCILIATION
import com.moneymanager.domain.model.reconciliation.ReconciliationLeg
import com.moneymanager.domain.model.reconciliation.ReconciliationSource
import com.moneymanager.domain.repository.TransactionReadRepository
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.importengineapi.setReconciliationLinks
import com.moneymanager.importengineapi.setTradeExcluded
import com.moneymanager.importengineapi.setTransferExcluded
import com.moneymanager.reconciliation.BulkCopyPlan
import com.moneymanager.reconciliation.LegMatch
import com.moneymanager.reconciliation.acceptMatches
import com.moneymanager.reconciliation.applyAutoLinks
import com.moneymanager.reconciliation.copyToMoneyManager
import com.moneymanager.reconciliation.createAndLinkAccounts
import com.moneymanager.tasks.Progress
import com.moneymanager.tasks.TaskManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.time.Clock

/** Rows a bulk run writes per engine call: one transaction each, with the progress bar moving between them. */
private const val BULK_CHUNK = 50

/** What a write leaves behind that must survive switching source while it runs, unlike the rest of the actions. */
@Stable
internal class ReconciliationWriteState {
    var error by mutableStateOf<String?>(null)

    /** Set on the click itself: the task list only shows the run a recomposition later. */
    var bulkSubmitted by mutableStateOf(false)
    var creatingAll by mutableStateOf(false)
    var refreshKey by mutableStateOf(0)
}

/**
 * The writes the External Account Reconciliation screen makes, and how far each has got. Comparisons aren't a Flow, so
 * every write that succeeds asks for one again through [refreshKey].
 */
@Stable
internal class ReconciliationActions(
    private val source: ReconciliationSource,
    private val cache: ReconciliationCache,
    private val importEngine: ImportEngine,
    private val transactionRepository: TransactionReadRepository,
    private val scope: CoroutineScope,
    private val taskManager: TaskManager,
    private val refreshViews: suspend () -> Unit,
    state: ReconciliationWriteState,
) {
    var error by state::error
    var bulkSubmitted by state::bulkSubmitted
    var creatingAll by state::creatingAll
    var refreshKey by state::refreshKey
    var linkingAll by mutableStateOf(false)

    /** Shown on the wallet the person was linking, which may be far below the list's top. */
    val linkErrors = mutableStateMapOf<AccountId, String>()

    /**
     * The rows a "Copy all" click covers, and where the person said rows to or from an account no link decides go: the
     * dialog plans from them, so it says what it will book and what it can't before anything is written.
     */
    var copyAllRequest by mutableStateOf<List<List<ReconciliationLeg>>?>(null)
    var copyAllChosen by mutableStateOf(emptyMap<AccountId, AccountId>())

    val bulkKey = "reconciliation-bulk-${source.name}"

    val writing: Boolean
        get() = bulkSubmitted || linkingAll || taskManager.tasks.value.any { it.key == bulkKey && it.isRunning }

    fun refresh() {
        cache.invalidate(source.name)
        refreshKey++
    }

    fun setLinks(
        shadow: AccountId,
        realIds: Set<AccountId>,
    ) {
        scope.launch {
            runCatchingUnlessCancelled { importEngine.setReconciliationLinks(shadow, realIds) }
                .onSuccess { linkErrors.remove(shadow) }
                .onFailure { linkErrors[shadow] = "Linking failed: ${it.message}" }
        }
    }

    // Legs aren't a Flow, so every write reloads them.
    fun write(
        what: String,
        block: suspend () -> Unit,
    ) {
        scope.launch {
            runCatchingUnlessCancelled { block() }
                .onSuccess {
                    error = null
                    refresh()
                }.onFailure { error = "$what failed: ${it.message}" }
        }
    }

    fun storeMatch(legs: List<ReconciliationLeg>) =
        write("Matching") { importEngine.acceptMatches(listOf(legs.map { it.transactionRef }.distinct())) }

    // Ignoring a source row excludes every transaction of its movement (a trade and its fee, say).
    suspend fun applyIgnored(
        legs: List<ReconciliationLeg>,
        ignored: Boolean,
    ) {
        val reason = IGNORED_IN_RECONCILIATION.takeIf { ignored }
        val refs = legs.map { it.transactionRef }.distinct()
        refs.filterIsInstance<TradeId>().forEach { importEngine.setTradeExcluded(it, reason) }
        val transferIds = refs.filterIsInstance<TransferId>()
        if (transferIds.isNotEmpty()) {
            transactionRepository.getTransactionsByIds(transferIds).values.forEach { importEngine.setTransferExcluded(it, reason) }
        }
    }

    fun setIgnored(
        legs: List<ReconciliationLeg>,
        ignored: Boolean,
    ) = write(if (ignored) "Ignoring" else "Un-ignoring") { applyIgnored(legs, ignored) }

    fun <T> runBulk(
        title: String,
        what: String,
        items: List<T>,
        afterAll: suspend () -> Unit = {},
        apply: suspend (List<T>) -> Unit,
    ) {
        if (writing) return
        bulkSubmitted = true
        val id =
            taskManager.start(bulkKey, title, "Starting") {
                try {
                    var done = 0
                    items.chunked(BULK_CHUNK).forEach { chunk ->
                        report(Progress.counted(what, done, items.size))
                        apply(chunk)
                        done += chunk.size
                    }
                    report(Progress.counted(what, done, items.size))
                    afterAll()
                    "$done done"
                } finally {
                    refresh()
                    bulkSubmitted = false
                }
            }
        if (id == null) bulkSubmitted = false
    }

    fun storeMatches(matches: List<LegMatch>) =
        runBulk("Accepting ${matches.size} matches", "Accepting matches", matches) { chunk ->
            importEngine.acceptMatches(chunk.map { it.memberTransactions() })
        }

    fun ignoreAll(legs: List<ReconciliationLeg>) =
        runBulk("Ignoring ${legs.size} rows", "Ignoring rows", legs) { chunk -> applyIgnored(chunk, ignored = true) }

    fun planCopyAll(movements: List<List<ReconciliationLeg>>) {
        copyAllChosen = emptyMap()
        copyAllRequest = movements
    }

    fun copyAllToMoneyManager(plan: BulkCopyPlan) =
        runBulk(
            "Copying ${plan.copies.size} rows to Money Manager",
            "Copying to Money Manager",
            plan.copies,
            afterAll = refreshViews,
        ) { chunk -> importEngine.copyToMoneyManager(chunk) }

    fun createAll(plan: Map<AccountId, String>) {
        creatingAll = true
        scope.launch {
            runCatchingUnlessCancelled { importEngine.createAndLinkAccounts(plan, Clock.System.now()) }
                .onSuccess { error = null }
                .onFailure { error = "Creating accounts failed: ${it.message}" }
            creatingAll = false
        }
    }

    fun linkAll(plan: Map<AccountId, AccountId>) {
        linkingAll = true
        scope.launch {
            try {
                runCatchingUnlessCancelled { importEngine.applyAutoLinks(plan) }
                    .onSuccess { error = null }
                    .onFailure { error = "Linking accounts failed: ${it.message}" }
            } finally {
                linkingAll = false
            }
        }
    }
}

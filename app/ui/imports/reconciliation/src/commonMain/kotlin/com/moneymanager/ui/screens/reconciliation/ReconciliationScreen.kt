package com.moneymanager.ui.screens.reconciliation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.domain.model.RelationshipId
import com.moneymanager.domain.model.reconciliation.ReconciliationLeg
import com.moneymanager.domain.model.reconciliation.ReconciliationSource
import com.moneymanager.domain.repository.AccountReadRepository
import com.moneymanager.domain.repository.CategoryReadRepository
import com.moneymanager.domain.repository.PersonReadRepository
import com.moneymanager.domain.repository.ReconciliationReadRepository
import com.moneymanager.domain.repository.TransactionReadRepository
import com.moneymanager.importengineapi.deleteRelationship
import com.moneymanager.presenter.error.rememberFlowAsStateWithSchemaErrorHandling
import com.moneymanager.presenter.error.rememberSchemaAwareCoroutineScope
import com.moneymanager.reconciliation.acceptMatches
import com.moneymanager.reconciliation.realAccounts
import com.moneymanager.tasks.Progress
import com.moneymanager.ui.foundation.LocalImportEngine
import com.moneymanager.ui.foundation.ReconciliationFocusState
import com.moneymanager.ui.foundation.rememberPersistedState
import com.moneymanager.ui.tasks.LocalTaskManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.serializer
import kotlin.time.Duration

/**
 * Compares each reconciliation source (a CSV strategy with a `ReconciliationConfig`, e.g. Koinly)
 * against the real accounts its wallets are linked to. Wallets whose name matches a real account are
 * linked automatically; the rest are listed first as something to fix — link to an existing account or
 * create one. Below that, two tabs. **Unmatched**: near matches to accept, the source's movements Money Manager
 * lacks (to ignore or match by hand to real transactions picked from around that time), and real movements the
 * source lacks. **Matched**: exact matches, the matches a person stored (to unmatch), and ignored source rows (to bring
 * back). Every list is grouped by wallet and month.
 */
@Composable
fun ReconciliationScreen(
    reconciliationRepository: ReconciliationReadRepository,
    accountRepository: AccountReadRepository,
    categoryRepository: CategoryReadRepository,
    personRepository: PersonReadRepository,
    transactionRepository: TransactionReadRepository,
    onOpenLeg: (ReconciliationLeg) -> Unit,
    onOpenSource: (ReconciliationLeg) -> Unit = {},
    refreshViews: suspend () -> Unit = {},
    pickerState: MatchPickerState = remember { MatchPickerState() },
    cache: ReconciliationCache = remember { ReconciliationCache() },
    focus: ReconciliationFocusState = remember { ReconciliationFocusState() },
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    val sources by rememberFlowAsStateWithSchemaErrorHandling(initial = null) { reconciliationRepository.getSources() }
    val loadedSources = sources
    if (loadedSources == null) {
        CircularProgressIndicator(modifier = Modifier.padding(16.dp))
        return
    }
    if (loadedSources.isEmpty()) {
        Text(
            "No reconciliation sources yet. Install a reconciliation strategy (e.g. Koinly) from the strategy " +
                "catalog, then import its export on the Files tab.",
            modifier = Modifier.padding(16.dp),
        )
        return
    }
    var selectedName by
        rememberPersistedState(
            "reconciliation.source",
            String.serializer(),
            restore = { name -> if (loadedSources.any { it.name == name }) name else loadedSources.first().name },
        ) { loadedSources.first().name }
    val source = loadedSources.firstOrNull { it.name == selectedName } ?: loadedSources.first()
    // A link elsewhere asked for a source: show it, and SourceReconciliation then opens the wallet and month.
    LaunchedEffect(focus.request, loadedSources) {
        focus.request?.let { request -> if (loadedSources.any { it.name == request.sourceName }) selectedName = request.sourceName }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (loadedSources.size > 1) {
            FlowRow(modifier = Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                loadedSources.forEach {
                    FilterChip(selected = it.name == source.name, onClick = { selectedName = it.name }, label = { Text(it.name) })
                }
            }
        }
        SourceReconciliation(
            source = source,
            reconciliationRepository = reconciliationRepository,
            accountRepository = accountRepository,
            categoryRepository = categoryRepository,
            personRepository = personRepository,
            transactionRepository = transactionRepository,
            onOpenLeg = onOpenLeg,
            onOpenSource = onOpenSource,
            refreshViews = refreshViews,
            pickerState = pickerState,
            cache = cache,
            focus = focus,
            dispatcher = dispatcher,
        )
    }
}

@Composable
private fun SourceReconciliation(
    source: ReconciliationSource,
    reconciliationRepository: ReconciliationReadRepository,
    accountRepository: AccountReadRepository,
    categoryRepository: CategoryReadRepository,
    personRepository: PersonReadRepository,
    transactionRepository: TransactionReadRepository,
    onOpenLeg: (ReconciliationLeg) -> Unit,
    onOpenSource: (ReconciliationLeg) -> Unit,
    refreshViews: suspend () -> Unit,
    pickerState: MatchPickerState,
    cache: ReconciliationCache,
    focus: ReconciliationFocusState,
    dispatcher: CoroutineDispatcher,
) {
    val importEngine = LocalImportEngine.current
    val writeVersion by importEngine.writeVersion.collectAsState()
    val scope = rememberSchemaAwareCoroutineScope()
    val loadedShadows by rememberFlowAsStateWithSchemaErrorHandling(initial = null) {
        reconciliationRepository.getShadowAccounts()
    }
    val loadedLinks by rememberFlowAsStateWithSchemaErrorHandling(initial = null) {
        reconciliationRepository.getLinks()
    }
    val loadedAccounts by rememberFlowAsStateWithSchemaErrorHandling(initial = null) {
        accountRepository.getAllAccounts()
    }
    val allShadowAccounts = loadedShadows.orEmpty()
    val allLinks = loadedLinks.orEmpty()
    val accounts = loadedAccounts.orEmpty()

    val shadowAccounts = remember(allShadowAccounts, source) { allShadowAccounts.filter { it.sourceName == source.name } }
    val shadowIds = remember(shadowAccounts) { shadowAccounts.mapTo(mutableSetOf()) { it.accountId } }
    val links = remember(allLinks, shadowIds) { allLinks.filter { it.shadowAccountId in shadowIds } }
    val real = remember(accounts, allShadowAccounts) { realAccounts(accounts, allShadowAccounts) }
    val accountNames = remember(accounts) { accounts.associate { it.id to it.name } }
    val allShadowIds = remember(allShadowAccounts) { allShadowAccounts.mapTo(mutableSetOf()) { it.accountId } }
    val existingNames = remember(accounts) { accounts.mapTo(mutableSetOf()) { it.name } }

    val taskManager = LocalTaskManager.current
    val tasks by taskManager.tasks.collectAsState()
    val writeState = remember { ReconciliationWriteState() }
    val actions =
        remember(source) {
            ReconciliationActions(source, cache, importEngine, transactionRepository, scope, taskManager, refreshViews, writeState)
        }
    val bulkTask = tasks.firstOrNull { it.key == actions.bulkKey && it.isRunning }
    val bulkRunning = actions.bulkSubmitted || bulkTask != null
    val writing = bulkRunning || actions.linkingAll
    val linkableIds =
        remember(source, shadowAccounts) {
            shadowAccounts.filter(source::isLinkable).mapTo(mutableSetOf()) { it.accountId }
        }

    var walletRefreshKey by remember { mutableStateOf(0) }
    val comparison =
        rememberComparison(
            source = source,
            shadowIds = shadowIds,
            links = links,
            linkableIds = linkableIds,
            inputsLoaded = loadedShadows != null && loadedLinks != null,
            refreshKey = actions.refreshKey,
            writeVersion = writeVersion,
            writing = writing,
            reconciliationRepository = reconciliationRepository,
            cache = cache,
            dispatcher = dispatcher,
        )
    val result = comparison.result

    val linkInputs =
        if (loadedShadows == null || loadedLinks == null || loadedAccounts == null) {
            null
        } else {
            WalletLinkInputs(source, shadowAccounts, links, real, accounts)
        }
    val walletPlans = rememberWalletPlans(linkInputs, walletRefreshKey, writing, actions, importEngine, cache, dispatcher)
    val listing = rememberWalletListing(source.name, walletPlans, shadowAccounts, links, accountNames)
    val hideUnknownAssetsState =
        rememberPersistedState("reconciliation.hideUnknownAssets", Boolean.serializer()) { true }
    var hideUnknownAssets by hideUnknownAssetsState
    val tabState = rememberPersistedState("reconciliation.tab", ResultTab.serializer()) { ResultTab.UNMATCHED }
    var tab by tabState
    val walletNames =
        remember(source, shadowAccounts, accountNames) {
            accountNames + shadowAccounts.associate { it.accountId to source.walletName(it) }
        }
    var groups by remember(result, hideUnknownAssets, walletNames) { mutableStateOf<ReconciliationGroups?>(null) }
    LaunchedEffect(result, hideUnknownAssets, walletNames, dispatcher) {
        val comparison = result ?: return@LaunchedEffect
        groups =
            withContext(dispatcher) {
                ReconciliationGroups(comparison, hideUnknownAssets) { walletNames[it].orEmpty() }
            }
    }
    val showUnlinkedState = rememberSaveable(source.name) { mutableStateOf(false) }
    var showUnlinked by showUnlinkedState
    val linkedOpenState =
        remember(
            source,
            listing.searchState.value
                .trim()
                .isNotEmpty(),
        ) {
            mutableStateOf(
                listing.searchState.value
                    .trim()
                    .isNotEmpty(),
            )
        }
    val expanded = remember(source) { mutableStateMapOf<String, Boolean>() }
    // The movement a link named stays marked, as the CSV screen marks the row it was sent to.
    val highlightedLeafState = remember(source) { mutableStateOf<Long?>(null) }
    val view = ResultViewState(tabState, showUnlinkedState, hideUnknownAssetsState, expanded, highlightedLeafState)
    val listState = rememberLazyListState()
    // Where each row of the list is, as the list was last built, to scroll to the one a link named.
    val indexByKey = remember { mutableMapOf<Any, Int>() }
    FocusRequestedMovement(focus, source, comparison, shadowIds, links, listing.linksByWallet, groups, view, listState, indexByKey)
    val copyChoices =
        remember(source, existingNames, allShadowIds) {
            CopyAccountChoices(source.name, accountRepository, categoryRepository, personRepository, existingNames) {
                it.id !in allShadowIds
            }
        }

    when {
        bulkRunning -> ReconciliationProgress(bulkTask?.progress ?: Progress("Starting"))
        actions.linkingAll -> ReconciliationProgress(Progress("Linking suggested accounts"))
        walletPlans == null -> ReconciliationProgress(Progress("Finding account links"))
        result == null -> ReconciliationProgress(comparison.progress ?: Progress("Loading transactions"))
        groups == null -> ReconciliationProgress(Progress("Grouping reconciliation results"))
    }

    LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        IndexingScope(this, indexByKey).run {
            item {
                SummaryHeader(source, result, hideUnknownAssets, onRefresh = {
                    cache.invalidateWalletPlans(source.name)
                    walletRefreshKey++
                    actions.refresh()
                })
            }
            actions.error?.let { message ->
                item { Text(message, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 4.dp)) }
            }
            walletSections(
                source = source,
                listing = listing,
                linkedOpenState = linkedOpenState,
                actions = actions,
                writing = writing,
                accountNames = accountNames,
                existingNames = existingNames,
                allShadowIds = allShadowIds,
                counts = groups?.counts.orEmpty(),
                accountRepository = accountRepository,
                categoryRepository = categoryRepository,
                personRepository = personRepository,
            )
            val loaded = result ?: return@run
            val prepared = groups ?: return@run
            resultTabs(
                source = source,
                loaded = loaded,
                prepared = prepared,
                tab = tab,
                onSelectTab = { tab = it },
                showUnlinked = showUnlinked,
                onShowUnlinked = { showUnlinked = it },
                hideUnknownAssets = hideUnknownAssets,
                onHideUnknownAssets = { hideUnknownAssets = it },
                expanded = expanded,
                highlight = highlightedLeafState.value,
                accountNames = accountNames,
                writing = writing,
                onOpenLeg = onOpenLeg,
                actions =
                    ResultActions(
                        accept = { match -> actions.write("Matching") { importEngine.acceptMatches(listOf(match.memberTransactions())) } },
                        acceptAll = actions::storeMatches,
                        unmatch = { id -> actions.write("Unmatching") { importEngine.deleteRelationship(RelationshipId(id)) } },
                        setIgnored = actions::setIgnored,
                        ignoreAll = actions::ignoreAll,
                        copyAll = actions::planCopyAll,
                        select = { pickerState.open(it.pickerKey) },
                    ),
            )
        }
    }

    CopyAllDialogHost(actions, source.name, shadowAccounts, links, accountNames, copyChoices)
    MatchPickerDialogHost(
        actions = actions,
        sourceName = source.name,
        result = result,
        shadowAccounts = shadowAccounts,
        links = links,
        accountNames = accountNames,
        copyChoices = copyChoices,
        pickerState = pickerState,
        importEngine = importEngine,
        refreshViews = refreshViews,
        onOpenLeg = onOpenLeg,
        onOpenSource = onOpenSource,
    )
}

/**
 * [runCatching] that lets cancellation propagate. A write here routinely updates the very flows its
 * effect is keyed on, restarting (so cancelling) it before `import()` returns; that is not a failure.
 */
internal inline fun <T> runCatchingUnlessCancelled(block: () -> T): Result<T> =
    runCatching(block).onFailure { if (it is CancellationException) throw it }

internal fun formatDelta(delta: Duration): String = delta.absoluteValue.toString().let { if (delta.isNegative()) "-$it" else "+$it" }

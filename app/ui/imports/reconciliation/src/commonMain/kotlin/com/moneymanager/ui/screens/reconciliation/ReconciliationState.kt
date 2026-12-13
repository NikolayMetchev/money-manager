package com.moneymanager.ui.screens.reconciliation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.reconciliation.ReconciliationLink
import com.moneymanager.domain.model.reconciliation.ReconciliationSource
import com.moneymanager.domain.model.reconciliation.ShadowAccount
import com.moneymanager.domain.repository.ReconciliationReadRepository
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.reconciliation.ReconciliationResult
import com.moneymanager.reconciliation.UnlinkedWallet
import com.moneymanager.reconciliation.applyAutoLinks
import com.moneymanager.reconciliation.planAccountCreation
import com.moneymanager.reconciliation.planAutoLinks
import com.moneymanager.reconciliation.planSuggestedLinks
import com.moneymanager.reconciliation.reconcile
import com.moneymanager.reconciliation.unlinkedWallets
import com.moneymanager.tasks.Progress
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** The comparison shown, the wallets and links it was made for and, while it is being made, how far it has got. */
internal class Comparison(
    val result: ReconciliationResult?,
    val madeFor: Pair<Set<AccountId>, List<ReconciliationLink>>?,
    val progress: Progress?,
)

@Composable
internal fun rememberComparison(
    source: ReconciliationSource,
    shadowIds: Set<AccountId>,
    links: List<ReconciliationLink>,
    linkableIds: Set<AccountId>,
    inputsLoaded: Boolean,
    refreshKey: Int,
    writeVersion: Long,
    writing: Boolean,
    reconciliationRepository: ReconciliationReadRepository,
    cache: ReconciliationCache,
    dispatcher: CoroutineDispatcher,
): Comparison {
    var result by remember { mutableStateOf(cache.peek(source.name, writeVersion)) }
    // The wallets and links the result was made for: the one shown at first may be a kept result for inputs not loaded yet.
    var resultFor by remember { mutableStateOf<Pair<Set<AccountId>, List<ReconciliationLink>>?>(null) }
    var progress by remember { mutableStateOf<Progress?>(null) }
    LaunchedEffect(source, shadowIds, links, refreshKey, writeVersion, writing, linkableIds, inputsLoaded, dispatcher) {
        // Each chunk bumps writeVersion. Reload once the bulk task has finished.
        if (writing || !inputsLoaded) return@LaunchedEffect
        cache.get(source.name, shadowIds, links, writeVersion)?.let {
            result = it
            resultFor = shadowIds to links
            return@LaunchedEffect
        }
        result = null
        progress = Progress("Loading ${source.name} transactions")
        val sourceLegs = reconciliationRepository.getLegs(shadowIds)
        progress = Progress("Loading Money Manager transactions")
        val realLegs = reconciliationRepository.getLegs(links.map { it.realAccountId }.toSet())
        val computed =
            withContext(dispatcher) {
                val unlinkedIds = linkableIds - links.map { it.shadowAccountId }.toSet()
                reconcile(sourceLegs, links, realLegs, onProgress = {
                    ensureActive()
                    progress = it
                }).copy(unlinkedLegs = sourceLegs.filter { it.accountId in unlinkedIds && !it.isExcluded })
            }
        cache.put(source.name, shadowIds, links, writeVersion, computed)
        result = computed
        resultFor = shadowIds to links
    }
    return Comparison(result, resultFor, progress)
}

/** The wallets not linked yet and what can be done for each, linking those whose name matches along the way. */
@Composable
internal fun rememberWalletPlans(
    linkInputs: WalletLinkInputs?,
    walletRefreshKey: Int,
    writing: Boolean,
    actions: ReconciliationActions,
    importEngine: ImportEngine,
    cache: ReconciliationCache,
    dispatcher: CoroutineDispatcher,
): WalletPlans? {
    var walletPlans by remember(cache, linkInputs, walletRefreshKey) {
        mutableStateOf(linkInputs?.let(cache::getWalletPlans))
    }
    var pendingAutomatic by remember(cache, linkInputs, walletRefreshKey) {
        mutableStateOf<Map<AccountId, AccountId>?>(null)
    }
    LaunchedEffect(cache, linkInputs, walletRefreshKey, dispatcher) {
        val inputs = linkInputs ?: return@LaunchedEffect
        if (walletPlans != null) return@LaunchedEffect
        val [automatic, prepared] =
            withContext(dispatcher) {
                val automatic = planAutoLinks(inputs.source, inputs.shadowAccounts, inputs.links, inputs.realAccounts)
                val unlinked = unlinkedWallets(inputs.source, inputs.shadowAccounts, inputs.links, inputs.realAccounts)
                val creation =
                    planAccountCreation(inputs.source, unlinked.filterNot { it.wallet.autoLinkDeclined }.map { it.wallet }, inputs.accounts)
                automatic to
                    WalletPlans(
                        unlinked,
                        creation,
                        planSuggestedLinks(
                            unlinked,
                            inputs.links.mapTo(mutableSetOf()) { it.realAccountId } + automatic.values,
                        ),
                    )
            }
        walletPlans = prepared
        if (automatic.isEmpty()) cache.putWalletPlans(inputs, prepared) else pendingAutomatic = automatic
    }
    LaunchedEffect(cache, linkInputs, walletRefreshKey, writing, pendingAutomatic) {
        val inputs = linkInputs ?: return@LaunchedEffect
        val automatic = pendingAutomatic ?: return@LaunchedEffect
        val prepared = walletPlans ?: return@LaunchedEffect
        if (writing) return@LaunchedEffect
        runCatchingUnlessCancelled { importEngine.applyAutoLinks(automatic) }
            .onSuccess { cache.putWalletPlans(inputs, prepared) }
            .onFailure { actions.error = "Automatic linking failed: ${it.message}" }
        pendingAutomatic = null
    }
    return walletPlans
}

/** The wallets as the screen lists them: narrowed by the account search, the unlinked ones split by suggestion. */
internal class WalletListing(
    val searchState: MutableState<String>,
    val unlinked: List<UnlinkedWallet>,
    val linksByWallet: Map<AccountId, List<AccountId>>,
    val visibleUnlinked: List<UnlinkedWallet>,
    val visibleLinked: List<ShadowAccount>,
    val withSuggestion: List<UnlinkedWallet>,
    val withoutSuggestion: List<UnlinkedWallet>,
    val showSuggestions: Boolean,
    val suggestionTabState: MutableState<Boolean?>,
    val walletsInTab: List<UnlinkedWallet>,
    val visibleCreatePlan: Map<AccountId, String>,
    val visibleLinkPlan: Map<AccountId, AccountId>,
)

@Composable
internal fun rememberWalletListing(
    sourceName: String,
    walletPlans: WalletPlans?,
    shadowAccounts: List<ShadowAccount>,
    links: List<ReconciliationLink>,
    accountNames: Map<AccountId, String>,
): WalletListing {
    val unlinked = walletPlans?.unlinked.orEmpty()
    val createPlan = walletPlans?.creation.orEmpty()
    val searchState = rememberSaveable(sourceName) { mutableStateOf("") }
    val accountQuery = searchState.value.trim()
    val linksByWallet = remember(links) { links.groupBy({ it.shadowAccountId }, { it.realAccountId }) }
    val visibleUnlinked =
        remember(unlinked, accountQuery) {
            unlinked.filter { it.wallet.name.contains(accountQuery, ignoreCase = true) }
        }
    val visibleLinked =
        remember(shadowAccounts, linksByWallet, accountNames, accountQuery) {
            shadowAccounts
                .filter { wallet ->
                    val realIds = linksByWallet[wallet.accountId] ?: return@filter false
                    wallet.name.contains(accountQuery, ignoreCase = true) ||
                        realIds.any { accountNames[it]?.contains(accountQuery, ignoreCase = true) == true }
                }.sortedBy { it.name.lowercase() }
        }
    val [withSuggestion, withoutSuggestion] = remember(visibleUnlinked) { visibleUnlinked.partition { it.suggestion != null } }
    val suggestionTabState = rememberSaveable(sourceName) { mutableStateOf<Boolean?>(null) }
    val showSuggestions = suggestionTabState.value ?: unlinked.any { it.suggestion != null }
    val walletsInTab = if (showSuggestions) withSuggestion else withoutSuggestion
    val walletIdsInTab = remember(walletsInTab) { walletsInTab.mapTo(mutableSetOf()) { it.wallet.accountId } }
    val visibleCreatePlan = remember(createPlan, walletIdsInTab) { createPlan.filterKeys { it in walletIdsInTab } }
    val suggestedLinks = walletPlans?.suggested.orEmpty()
    val visibleLinkPlan = remember(suggestedLinks, walletIdsInTab) { suggestedLinks.filterKeys { it in walletIdsInTab } }
    return WalletListing(
        searchState,
        unlinked,
        linksByWallet,
        visibleUnlinked,
        visibleLinked,
        withSuggestion,
        withoutSuggestion,
        showSuggestions,
        suggestionTabState,
        walletsInTab,
        visibleCreatePlan,
        visibleLinkPlan,
    )
}

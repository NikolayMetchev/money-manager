package com.moneymanager.ui.screens.reconciliation

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.reconciliation.ReconciliationLink
import com.moneymanager.domain.model.reconciliation.ReconciliationSource
import com.moneymanager.ui.foundation.ReconciliationFocusState

/** Opens the comparison at the movement a link named: its tab and tree opened down to it, then scrolled to the middle. */
@Composable
internal fun FocusRequestedMovement(
    focus: ReconciliationFocusState,
    source: ReconciliationSource,
    comparison: Comparison,
    shadowIds: Set<AccountId>,
    links: List<ReconciliationLink>,
    linksByWallet: Map<AccountId, List<AccountId>>,
    groups: ReconciliationGroups?,
    view: ResultViewState,
    listState: LazyListState,
    indexByKey: Map<Any, Int>,
) {
    var tab by view.tabState
    var showUnlinked by view.showUnlinkedState
    var highlightedLeaf by view.highlightedLeafState
    val hideUnknownAssets by view.hideUnknownAssetsState
    val expanded = view.expanded
    val result = comparison.result
    val resultFor = comparison.madeFor
    var scrollToLeaf by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(focus.request, source, result, resultFor, shadowIds, links, groups) {
        val request = focus.request ?: return@LaunchedEffect
        if (request.sourceName != source.name) return@LaunchedEffect
        val compared = result ?: return@LaunchedEffect
        if (groups == null) return@LaunchedEffect
        // Wait for a comparison of the wallets and links as loaded: finding the movement in one made too soon would fail and give up.
        if (shadowIds.isEmpty() || resultFor != (shadowIds to links)) return@LaunchedEffect
        val at = locateLeaf(compared, request.transactionId, hideUnknownAssets)
        if (at != null) {
            tab = at.tab
            showUnlinked = at.prefix == "unlinked-source"
            val wallet = "${at.prefix}-${at.wallet.id}"
            expanded[wallet] = true
            expanded["$wallet-${at.month}"] = true
            scrollToLeaf = request.transactionId
            highlightedLeaf = request.transactionId
        } else {
            // Not in any list (hidden, or not compared): at least open the wallet and month it belongs to.
            tab = ResultTab.UNMATCHED
            showUnlinked = request.walletAccountId !in linksByWallet
            listOf("near", "source-only", "unlinked-source", "mm-only", "accepted", "not-accepted", "ignored").forEach { prefix ->
                val wallet = "$prefix-${request.walletAccountId.id}"
                expanded[wallet] = true
                expanded["$wallet-${request.month}"] = true
            }
        }
        focus.clear()
    }
    // The list is rebuilt for the new tab and tree a frame or two later, so wait until the row has an index.
    LaunchedEffect(scrollToLeaf, groups) {
        val transactionId = scrollToLeaf ?: return@LaunchedEffect
        repeat(SCROLL_ATTEMPTS) { _ ->
            val index = indexByKey.entries.firstOrNull { entry -> leafHolds(entry.key, transactionId) }?.value
            if (index != null) {
                listState.scrollToItem(index)
                // Put it in the middle: it sits at the top now, so move the list back by half of what is left of the screen.
                withFrameNanos { }
                val layout = listState.layoutInfo
                layout.visibleItemsInfo.firstOrNull { item -> item.index == index }?.let { row ->
                    val viewport = layout.viewportEndOffset - layout.viewportStartOffset
                    listState.scrollBy(-(viewport - row.size).coerceAtLeast(0) / 2f)
                }
                scrollToLeaf = null
                return@LaunchedEffect
            }
            withFrameNanos { }
        }
        scrollToLeaf = null
    }
}

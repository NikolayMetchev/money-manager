package com.moneymanager.ui.screens.transactions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.moneymanager.compose.scrollbar.VerticalScrollbarForLazyList
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AccountRow
import com.moneymanager.domain.model.AssetId
import com.moneymanager.domain.model.TransactionId
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.repository.ExchangeOrderReadRepository
import com.moneymanager.presenter.error.rememberFlowAsStateWithSchemaErrorHandling
import com.moneymanager.presenter.error.rememberSchemaAwareCoroutineScope
import com.moneymanager.presenter.transactions.TransactionsEvent
import com.moneymanager.presenter.transactions.TransactionsModel
import com.moneymanager.ui.util.ScreenSizeClass
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** The loaded rows: centres on the transfer jumped to, then pages both ways as they are scrolled. */
@Composable
internal fun TransactionsList(
    model: TransactionsModel,
    displayedLines: List<TransactionLine>,
    scrollToTransferId: TransferId?,
    selectedAssetState: MutableState<AssetId?>,
    highlightedTransactionState: MutableState<TransactionId?>,
    accounts: List<Account>,
    screenSizeClass: ScreenSizeClass,
    actions: TransactionRowActions,
) {
    var selectedAssetId by selectedAssetState
    var highlightedTransactionId by highlightedTransactionState
    val runningBalances = model.rows
    val isLoadingPage = model.extending
    val eventSink = model.eventSink
    // The collectors below outlive a recomposition, so they read the model through this, never the one they started with.
    val latestModel by rememberUpdatedState(model)
    // Coroutine scope for scroll animations
    val scrollScope = rememberSchemaAwareCoroutineScope()
    val listState = rememberLazyListState()

    // Scroll to specific transaction if requested. The scroll must run exactly once per
    // target: keying on the load generation re-fires the effect after each first-page
    // (re)load — including the currency-filtered reload the first pass triggers — while
    // pagination prepends/appends don't re-fire it, so they can't yank the viewport back
    // to the anchor. The latch stops later reloads (e.g. after edits) from re-centering.
    var hasScrolledToTarget by remember(scrollToTransferId) { mutableStateOf(false) }
    LaunchedEffect(scrollToTransferId, model.generation) {
        if (hasScrolledToTarget) return@LaunchedEffect
        scrollToTransferId?.let { targetTransferId ->
            // Set highlighted transaction (TransferId implements TransactionId)
            highlightedTransactionId = targetTransferId

            // First find the transaction in unfiltered list to get its currency
            val transaction = runningBalances.find { it.transactionId.id == targetTransferId.id }
            if (transaction == null) {
                // Absent from a fully loaded page means it doesn't exist in this account;
                // latch anyway so pagination (gated on the latch) isn't blocked forever.
                if (!isLoadingPage && runningBalances.isNotEmpty()) {
                    hasScrolledToTarget = true
                }
                return@let
            }

            // Set currency filter to match the transaction; that reloads the page, so the
            // centering scroll happens on the next pass over the filtered list
            val targetAssetId = transaction.transactionAmount.asset.id
            if (selectedAssetId != targetAssetId) {
                selectedAssetId = targetAssetId
                return@let
            }

            // Find the index in the list the LazyColumn actually renders (currency-filtered
            // pages minus hidden excluded rows) so the centering lands on the right row
            val index =
                displayedLines
                    .map { it.row }
                    .filter {
                        it.transactionAmount.asset.id == transaction.transactionAmount.asset.id
                    }.indexOfFirst { it.transactionId.id == targetTransferId.id }

            if (index < 0) {
                // The target is loaded but not rendered (e.g. in another currency's page)
                // — give up so pagination (gated on the latch) isn't blocked.
                hasScrolledToTarget = true
                return@let
            }
            // Centre the target in the viewport instead of pinning it to the very top.
            // animateScrollToItem places the item's top at viewport top + scrollOffset, so a
            // negative offset of (half viewport - half row) drops it to the middle. Wait for
            // the list to be measured first, otherwise viewportSize is still 0.
            val viewportHeight =
                snapshotFlow { listState.layoutInfo.viewportSize.height }.first { it > 0 }
            val rowHeight =
                listState.layoutInfo.visibleItemsInfo
                    .firstOrNull()
                    ?.size ?: 0
            val centeringOffset = -(viewportHeight / 2 - rowHeight / 2)
            try {
                listState.animateScrollToItem(index, centeringOffset)
            } finally {
                // Latch even when the animation is cancelled (e.g. the user grabs the
                // list), otherwise auto-pagination would stay gated forever.
                hasScrolledToTarget = true
            }
        }
    }

    // While a target scroll is pending, the list sits at position 0 (near the trigger
    // thresholds) and a prepend would shift item indices under the in-flight centering
    // animation, so hold off auto-pagination until the anchor scroll has run.
    val anchorScrollPending = scrollToTransferId != null && !hasScrolledToTarget

    // Trigger pagination when user scrolls near the end.
    // The loading/hasMore flags must NOT be keys of these effects: a page load flips them, and a key
    // change restarts the effect, which a slow query could then cancel on every retry. The model is
    // snapshot state, so the collect body reads its current values without them being keys.
    LaunchedEffect(listState, anchorScrollPending) {
        if (anchorScrollPending) return@LaunchedEffect
        snapshotFlow {
            val layoutInfo = listState.layoutInfo
            val lastVisibleIndex = layoutInfo.visibleItemsInfo.lastOrNull()?.index
            lastVisibleIndex?.let { it to layoutInfo.totalItemsCount }
        }.collect { indexAndCount ->
            val [lastVisibleIndex, totalItemsCount] = indexAndCount ?: return@collect
            // Load more when within 10 items of the end
            if (lastVisibleIndex >= totalItemsCount - 10 &&
                !latestModel.extending &&
                latestModel.hasOlder
            ) {
                eventSink(TransactionsEvent.LoadOlder)
            }
        }
    }

    // Trigger backward pagination when user scrolls near the beginning
    LaunchedEffect(listState, anchorScrollPending) {
        if (anchorScrollPending) return@LaunchedEffect
        snapshotFlow {
            val firstVisibleItem = listState.layoutInfo.visibleItemsInfo.firstOrNull()
            firstVisibleItem?.index
        }.collect { firstVisibleIndex ->
            // Load previous when within 5 items of the start
            val nearStart = firstVisibleIndex != null && firstVisibleIndex <= 5
            if (nearStart && !latestModel.extending && latestModel.hasNewer) {
                eventSink(TransactionsEvent.LoadNewer)
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.testTag("accountTransactionsList"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(
                items = displayedLines,
                // A same-account trade whose legs aren't both loaded yet still has a line per asset, so the asset
                // code keeps their keys unique.
                key = { "${it.row.transactionId}-${it.row.accountId}-${it.row.transactionAmount.asset.code}" },
            ) { line ->
                val runningBalance = line.row
                AccountTransactionCard(
                    runningBalance = runningBalance,
                    counterBalance = line.counterBalance,
                    accounts = accounts,
                    screenSizeClass = screenSizeClass,
                    isHighlighted = highlightedTransactionId == runningBalance.transactionId,
                    onEditClick = actions.onEditClick,
                    onEditTradeClick = actions.onEditTradeClick,
                    onAuditClick = actions.onAuditClick,
                    onDeleteClick = actions.onDeleteClick,
                    onOrderLinkClick = actions.onOrderLinkClick,
                    loadBreakdown = actions.loadBreakdown,
                    onBreakDownClick = actions.onBreakDownClick,
                    onFeeLinkClick = { linkedTransferId ->
                        val targetIndex =
                            displayedLines.indexOfFirst { it.row.transactionId.id == linkedTransferId.id }
                        if (targetIndex < 0) {
                            // The linked transfer isn't in the current list (different account/currency,
                            // or not yet loaded): navigate, which loads its page and scrolls to it.
                            actions.onFeeLinkClick(linkedTransferId)
                        } else {
                            // It's in this list: just move the highlight. Only scroll when it's
                            // off-screen — if it's already visible, leave the scroll position alone.
                            highlightedTransactionId = linkedTransferId
                            val alreadyVisible =
                                listState.layoutInfo.visibleItemsInfo.any { it.index == targetIndex }
                            if (!alreadyVisible) {
                                scrollScope.launch {
                                    val viewportHeight = listState.layoutInfo.viewportSize.height
                                    val rowHeight =
                                        listState.layoutInfo.visibleItemsInfo
                                            .firstOrNull()
                                            ?.size ?: 0
                                    listState.animateScrollToItem(targetIndex, -(viewportHeight / 2 - rowHeight / 2))
                                }
                            }
                        }
                    },
                    onAccountClick = { clickedAccountId ->
                        highlightedTransactionId = runningBalance.transactionId
                        selectedAssetId = runningBalance.transactionAmount.asset.id

                        // Notify parent to switch to the clicked account
                        actions.onAccountIdChange(clickedAccountId)

                        // Navigate to the clicked account (adds to navigation history),
                        // scrolling to this same transfer as seen from the other account's side.
                        val clickedAccount = accounts.find { it.id == clickedAccountId }
                        if (clickedAccount != null) {
                            actions.onAccountClick(
                                clickedAccountId,
                                clickedAccount.name,
                                runningBalance.transactionAmount.asset.id,
                                TransferId(runningBalance.transactionId.id),
                            )
                        }
                    },
                )
            }

            // Loading indicator at bottom
            if (isLoadingPage && model.hasOlder) {
                item {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            strokeWidth = 2.dp,
                        )
                    }
                }
            }
        }
        VerticalScrollbarForLazyList(
            lazyListState = listState,
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
        )
    }
}

/** Exchange accounts with imported orders get a shortcut to the per-account Orders list. */
@Composable
internal fun OrdersShortcut(
    exchangeOrderRepository: ExchangeOrderReadRepository,
    selectedAccountId: AccountId,
    allAccounts: List<Account>,
    onOrdersClick: (AccountId, String) -> Unit,
) {
    val orderCount by rememberFlowAsStateWithSchemaErrorHandling(selectedAccountId, initial = 0L) {
        exchangeOrderRepository.countOrdersByAccount(selectedAccountId)
    }
    if (orderCount > 0) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(
                onClick = {
                    val name = allAccounts.firstOrNull { it.id == selectedAccountId }?.name.orEmpty()
                    onOrdersClick(selectedAccountId, name)
                },
                modifier = Modifier.testTag("ordersButton"),
            ) {
                Text("Orders ($orderCount)")
            }
        }
    }
}

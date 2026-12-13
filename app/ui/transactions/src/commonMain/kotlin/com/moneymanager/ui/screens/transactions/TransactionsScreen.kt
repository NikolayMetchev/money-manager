@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.moneymanager.ui.screens.transactions

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.moneymanager.compose.scrollbar.VerticalScrollbarForLazyList
import com.moneymanager.domain.Maintenance
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AccountRow
import com.moneymanager.domain.model.AssetId
import com.moneymanager.domain.model.AssetIdSerializer
import com.moneymanager.domain.model.ExchangeOrderId
import com.moneymanager.domain.model.Trade
import com.moneymanager.domain.model.TradeId
import com.moneymanager.domain.model.TransactionId
import com.moneymanager.domain.model.TransactionKind
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.WellKnownIds
import com.moneymanager.domain.repository.AccountAttributeReadRepository
import com.moneymanager.domain.repository.AccountReadRepository
import com.moneymanager.domain.repository.AttributeTypeReadRepository
import com.moneymanager.domain.repository.CategoryReadRepository
import com.moneymanager.domain.repository.CryptoReadRepository
import com.moneymanager.domain.repository.CurrencyReadRepository
import com.moneymanager.domain.repository.ExchangeOrderReadRepository
import com.moneymanager.domain.repository.HolidayCalendarReadRepository
import com.moneymanager.domain.repository.PersonAccountOwnershipReadRepository
import com.moneymanager.domain.repository.PersonReadRepository
import com.moneymanager.domain.repository.RelationshipReadRepository
import com.moneymanager.domain.repository.TradeReadRepository
import com.moneymanager.domain.repository.TransactionReadRepository
import com.moneymanager.domain.repository.TransferSourceReadRepository
import com.moneymanager.importengineapi.deleteTransaction
import com.moneymanager.importengineapi.setBreakdown
import com.moneymanager.presenter.error.rememberFlowAsStateWithSchemaErrorHandling
import com.moneymanager.presenter.error.rememberSchemaAwareCoroutineScope
import com.moneymanager.presenter.transactions.TransactionRange
import com.moneymanager.presenter.transactions.TransactionsEvent
import com.moneymanager.presenter.transactions.presentTransactions
import com.moneymanager.query.TransactionQuery
import com.moneymanager.ui.components.DateRangeFilterFields
import com.moneymanager.ui.components.DestructiveConfirmDialog
import com.moneymanager.ui.components.EditAccountDialog
import com.moneymanager.ui.foundation.LocalImportEngine
import com.moneymanager.ui.foundation.LocalStartupProbe
import com.moneymanager.ui.foundation.StartupMilestone
import com.moneymanager.ui.foundation.rememberPersistedState
import com.moneymanager.ui.util.ScreenSizeClass
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer

@Composable
fun AccountTransactionsScreen(
    accountId: AccountId,
    transactionRepository: TransactionReadRepository,
    accountRepository: AccountReadRepository,
    categoryRepository: CategoryReadRepository,
    currencyRepository: CurrencyReadRepository,
    accountAttributeRepository: AccountAttributeReadRepository,
    attributeTypeRepository: AttributeTypeReadRepository,
    personRepository: PersonReadRepository,
    personAccountOwnershipRepository: PersonAccountOwnershipReadRepository,
    holidayCalendarRepository: HolidayCalendarReadRepository? = null,
    exchangeOrderRepository: ExchangeOrderReadRepository,
    maintenance: Maintenance,
    // Null disables trade editing; transfer-only callers needn't supply trade repositories.
    tradeRepository: TradeReadRepository? = null,
    relationshipRepository: RelationshipReadRepository? = null,
    cryptoRepository: CryptoReadRepository? = null,
    // With [relationshipRepository], enables "Break down…" (it tells a hand-made breakdown from an imported one).
    transferSourceRepository: TransferSourceReadRepository? = null,
    onAccountIdChange: (AccountId) -> Unit = {},
    onAssetIdChange: (AssetId?) -> Unit = {},
    onAccountClick: (AccountId, String, AssetId?, TransferId?) -> Unit = { _, _, _, _ -> },
    onAuditClick: (TransferId) -> Unit = {},
    onFeeLinkClick: (TransferId) -> Unit = {},
    onOrdersClick: (AccountId, String) -> Unit = { _, _ -> },
    onOrderLinkClick: (ExchangeOrderId) -> Unit = {},
    scrollToTransferId: TransferId? = null,
    initialAssetId: AssetId? = null,
    externalRefreshTrigger: Int = 0,
    onBack: () -> Unit = {},
) {
    val allAccounts by rememberFlowAsStateWithSchemaErrorHandling(initial = emptyList()) {
        accountRepository.getAllAccounts()
    }
    val accountBalances by rememberFlowAsStateWithSchemaErrorHandling(initial = emptyList()) {
        transactionRepository.getAccountBalances()
    }

    // Selected account state - synced with parent's accountId parameter
    var selectedAccountId by remember { mutableStateOf(accountId) }

    // Sync selectedAccountId when parent's accountId parameter changes
    LaunchedEffect(accountId) {
        selectedAccountId = accountId
    }

    // Highlighted transaction state
    var highlightedTransactionId by remember { mutableStateOf<TransactionId?>(null) }

    // Edit transaction state - stores the transfer ID to edit, actual transfer is fetched from repository
    var transactionIdToEdit by remember { mutableStateOf<TransferId?>(null) }
    var transactionToEdit by remember { mutableStateOf<Transfer?>(null) }
    var tradeIdToEdit by remember { mutableStateOf<TradeId?>(null) }
    var tradeToEdit by remember { mutableStateOf<Trade?>(null) }
    var tradeFees by remember { mutableStateOf<List<Transfer>>(emptyList()) }

    // Edit account state - stores the account selected for editing
    var accountToEdit by remember { mutableStateOf<Account?>(null) }

    // Refresh trigger - increment to force reload after edits
    var refreshTrigger by remember { mutableStateOf(0) }

    // The transfer being broken down by hand, and what its breakdown is now
    var breakdownWholeId by remember { mutableStateOf<TransferId?>(null) }
    var breakdownEdit by remember { mutableStateOf<BreakdownEdit?>(null) }

    // The row whose delete is awaiting confirmation
    var rowToDelete by remember { mutableStateOf<AccountRow?>(null) }
    val importEngine = LocalImportEngine.current

    // Fetch the actual transfer when transactionIdToEdit changes
    LaunchedEffect(transactionIdToEdit) {
        val id = transactionIdToEdit
        transactionToEdit =
            if (id != null) {
                transactionRepository.getTransactionById(id.id).first()
            } else {
                null
            }
    }

    LaunchedEffect(tradeIdToEdit, tradeRepository, relationshipRepository) {
        val id = tradeIdToEdit
        if (id == null || tradeRepository == null) {
            tradeToEdit = null
            tradeFees = emptyList()
        } else {
            tradeToEdit = tradeRepository.getTradeById(id).first()
            val feeIds =
                relationshipRepository
                    ?.getByTransaction(id)
                    ?.first()
                    .orEmpty()
                    .filter { it.relationshipType.id.id == WellKnownIds.FEE_RELATIONSHIP_TYPE_ID }
                    .flatMap { it.othersThan(id) }
                    .filterIsInstance<TransferId>()
            tradeFees = feeIds.mapNotNull { transactionRepository.getTransactionById(it.id).first() }
        }
    }

    // Coroutine scope for scroll animations and pagination
    val scrollScope = rememberSchemaAwareCoroutineScope()

    // The page of rows (paging, windowing and the first-page load) is the presenter's; this screen keeps the
    // viewport and the filters.
    val query = remember(transactionRepository) { TransactionQuery(transactionRepository) }
    val startupProbe = LocalStartupProbe.current

    val accountAssets =
        remember(accountBalances, selectedAccountId) {
            accountBalances
                .filter { it.accountId == selectedAccountId }
                .map { it.balance.asset }
                .distinctBy { it.id.id }
                .sortedBy { it.code }
        }

    // Selected currency state - initialized from parameter
    // Remembered per account so it survives opening an audit trail and coming back (the navigation
    // entry only carries the currency the screen was first opened with).
    var selectedAssetId by rememberPersistedState(
        "transactions.asset.${accountId.id}",
        AssetIdSerializer.nullable,
    ) { initialAssetId }

    // A currency chosen by navigation (e.g. clicking a row's account) wins over the remembered one. Keyed on the
    // account too: moving to another account reads that account's remembered currency, even when the navigation
    // asks for the same currency as before.
    LaunchedEffect(accountId, initialAssetId) {
        if (initialAssetId != null) selectedAssetId = initialAssetId
    }

    // Notify parent when selected currency changes
    LaunchedEffect(selectedAssetId) {
        onAssetIdChange(selectedAssetId)
    }

    // Only judge the selection once the balances have loaded: an empty list just means "not yet", and
    // clearing then would throw away the remembered asset on every return from an audit trail. Nor while the assets are
    // still the previous account's: moving to another account would clear the currency it remembers.
    LaunchedEffect(accountAssets) {
        val assetsLoaded = selectedAccountId == accountId && accountAssets.isNotEmpty()
        if (assetsLoaded && selectedAssetId != null && accountAssets.none { it.id == selectedAssetId }) {
            selectedAssetId = null
        }
    }

    // Pages are already filtered to the selected currency by the repository queries.
    // Whether to show transactions marked as excluded
    var showExcluded by rememberPersistedState("transactions.showExcluded", Boolean.serializer()) { false }
    var dateRange by rememberPersistedState("transactions.dateRange", TransactionDateRange.serializer()) { TransactionDateRange() }
    var showDates by rememberSaveable { mutableStateOf(false) }
    // Whether the person has set a range since a jump to a transfer, which shows it in full context until then.
    var rangeChosen by remember(scrollToTransferId) { mutableStateOf(false) }

    // Jumping to a particular transfer shows it in full context, so it drops the date range.
    LaunchedEffect(scrollToTransferId) {
        if (scrollToTransferId != null) dateRange = TransactionDateRange()
    }
    BoxWithConstraints(
        modifier =
            Modifier
                .fillMaxSize()
                .padding(16.dp),
    ) {
        // Calculate page size based on screen height
        val pageSize =
            remember(maxHeight) {
                val itemHeightDp = 60.dp
                val visibleItems = (maxHeight / itemHeightDp).toInt()
                (visibleItems * 1.5).toInt().coerceAtLeast(20)
            }

        val range =
            remember(dateRange, scrollToTransferId, rangeChosen) {
                // A jump to a transfer shows it in full context, so a remembered range waits until it is changed.
                if (scrollToTransferId != null && !rangeChosen) TransactionRange() else dateRange.toRange()
            }
        val model =
            presentTransactions(
                query = query,
                details = null,
                accountId = selectedAccountId,
                pageSize = pageSize,
                assetId = selectedAssetId,
                transferId = scrollToTransferId,
            )
        val eventSink = model.eventSink
        // Also when the account changes: the presenter starts that account again with no range.
        LaunchedEffect(range, model.accountId) {
            if (range != model.range) eventSink(TransactionsEvent.SetRange(range))
        }
        // The collectors below outlive a recomposition, so they read the model through this, never the one they started with.
        val latestModel by rememberUpdatedState(model)

        // Edits (this screen's and the parent's) already refreshed the balances; read the list again from the top.
        var reloadsSeen by remember { mutableStateOf(refreshTrigger + externalRefreshTrigger) }
        LaunchedEffect(refreshTrigger, externalRefreshTrigger) {
            val requested = refreshTrigger + externalRefreshTrigger
            if (requested != reloadsSeen) {
                reloadsSeen = requested
                eventSink(TransactionsEvent.Reload)
            }
        }

        val runningBalances = model.rows
        // The transfer jumped to is shown even when it is excluded and excluded rows are hidden (a payslip's earnings).
        val displayedRunningBalances =
            if (showExcluded) {
                runningBalances
            } else {
                runningBalances.filter { !it.isExcluded || it.transactionId == scrollToTransferId }
            }
        // What the list renders: a trade inside one account is one line, not a row per asset.
        val displayedLines = remember(displayedRunningBalances) { transactionLines(displayedRunningBalances) }
        val hasLoadedFirstPage = model.loaded
        val isLoadingPage = model.extending
        if (startupProbe != null) {
            LaunchedEffect(hasLoadedFirstPage) {
                if (hasLoadedFirstPage) startupProbe.reached(StartupMilestone.TRANSACTIONS_READY)
            }
        }

        val screenSizeClass = ScreenSizeClass.fromWidth(maxWidth)

        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onBack, modifier = Modifier.testTag("accountTransactionsBack")) {
                    Text("← Back")
                }
                Text(
                    text = allAccounts.firstOrNull { it.id == selectedAccountId }?.name ?: "Account",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
                allAccounts.firstOrNull { it.id == selectedAccountId }?.let { account ->
                    IconButton(onClick = { accountToEdit = account }) {
                        Text("⚙️")
                    }
                }
            }

            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                androidx.compose.material3.Checkbox(
                    checked = showExcluded,
                    onCheckedChange = { showExcluded = it },
                )
                Text(
                    text = "Show excluded",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.clickable { showExcluded = !showExcluded },
                )
                IconButton(
                    onClick = { showDates = !showDates },
                    modifier =
                        Modifier.semantics {
                            contentDescription = "Filter transactions by date"
                        },
                ) {
                    Text("\uD83D\uDCC5", style = MaterialTheme.typography.bodyLarge)
                }
                AssetFilterDropdown(
                    assets = accountAssets,
                    selectedAssetId = selectedAssetId?.id,
                    onSelected = { selectedAssetId = it?.id },
                )
            }

            if (showDates || dateRange.isActive) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DateRangeFilterFields(
                        from = dateRange.from,
                        to = dateRange.to,
                        onFromChange = {
                            rangeChosen = true
                            dateRange = dateRange.copy(from = it)
                        },
                        onToChange = {
                            rangeChosen = true
                            dateRange = dateRange.copy(to = it)
                        },
                        fromLabel = "Transactions from (date)",
                        toLabel = "Transactions to (date)",
                    )
                }
            }

            // Transactions Section (70% of screen) - with independent loading
            if (!hasLoadedFirstPage) {
                // Loading indicator for transactions
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(36.dp),
                        strokeWidth = 3.dp,
                    )
                }
            } else if (runningBalances.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text =
                            if (model.error != null) {
                                "Couldn't load these transactions."
                            } else if (dateRange.isActive) {
                                "No transactions in this period."
                            } else if (selectedAssetId != null) {
                                "No transactions for selected currency."
                            } else {
                                "No transactions yet for this account."
                            },
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                // Column Headers - use fixed font size to ensure consistency
                val headerStyle = MaterialTheme.typography.labelSmall
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Reconciliation column heading: blank; the per-row tick/cross icons are
                    // self-explanatory via their tooltips.
                    Spacer(modifier = Modifier.width(TransactionColumns.ICON_WIDTH))
                    // Transaction type column heading: an icon whose tooltip legends the per-row icons.
                    Box(modifier = Modifier.width(TransactionColumns.ICON_WIDTH), contentAlignment = Alignment.Center) {
                        TooltipBox(
                            positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
                            tooltip = {
                                PlainTooltip {
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            text = "Transaction type",
                                            style = MaterialTheme.typography.labelMedium,
                                        )
                                        TransactionKind.entries.forEach { kind ->
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                Icon(
                                                    imageVector = kind.icon(),
                                                    contentDescription = null,
                                                    modifier = Modifier.size(14.dp),
                                                )
                                                Text(
                                                    text = kind.displayLabel(),
                                                    style = MaterialTheme.typography.bodySmall,
                                                )
                                            }
                                        }
                                    }
                                }
                            },
                            state = rememberTooltipState(),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Info,
                                contentDescription = "Transaction type",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                    Text(
                        text = "Date",
                        style = headerStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.weight(TransactionColumns.DATE_WEIGHT),
                    )
                    if (screenSizeClass != ScreenSizeClass.Compact) {
                        Text(
                            text = "Time",
                            style = headerStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.weight(TransactionColumns.TIME_WEIGHT),
                        )
                    }
                    Text(
                        text = "Account",
                        style = headerStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.weight(TransactionColumns.ACCOUNT_WEIGHT).padding(horizontal = TransactionColumns.CELL_PADDING),
                    )
                    Text(
                        text = "Description",
                        style = headerStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        modifier =
                            Modifier
                                .weight(TransactionColumns.DESCRIPTION_WEIGHT)
                                .padding(horizontal = TransactionColumns.CELL_PADDING),
                    )
                    Text(
                        text = "Amount",
                        style = headerStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.End,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.weight(TransactionColumns.AMOUNT_WEIGHT),
                    )
                    Text(
                        text = "Balance",
                        style = headerStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.End,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.weight(TransactionColumns.BALANCE_WEIGHT).padding(start = TransactionColumns.CELL_PADDING),
                    )
                    // The rows' action buttons
                    Spacer(modifier = Modifier.width(TransactionColumns.ACTIONS_WIDTH))
                }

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

                // Exchange accounts with imported orders get a shortcut to the per-account Orders list.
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
                                accounts = allAccounts,
                                screenSizeClass = screenSizeClass,
                                isHighlighted = highlightedTransactionId == runningBalance.transactionId,
                                onEditClick = { transfer ->
                                    transactionIdToEdit = transfer.id
                                },
                                onEditTradeClick = { tradeIdToEdit = it },
                                onAuditClick = onAuditClick,
                                onDeleteClick = { rowToDelete = it },
                                onOrderLinkClick = onOrderLinkClick,
                                loadBreakdown =
                                    relationshipRepository?.let { relationships ->
                                        { whole -> breakdownItems(relationships, transactionRepository, whole) }
                                    },
                                onBreakDownClick =
                                    if (relationshipRepository != null && transferSourceRepository != null) {
                                        { whole -> breakdownWholeId = whole }
                                    } else {
                                        null
                                    },
                                onFeeLinkClick = { linkedTransferId ->
                                    val targetIndex =
                                        displayedLines.indexOfFirst { it.row.transactionId.id == linkedTransferId.id }
                                    if (targetIndex < 0) {
                                        // The linked transfer isn't in the current list (different account/currency,
                                        // or not yet loaded): navigate, which loads its page and scrolls to it.
                                        onFeeLinkClick(linkedTransferId)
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
                                    onAccountIdChange(clickedAccountId)

                                    // Navigate to the clicked account (adds to navigation history),
                                    // scrolling to this same transfer as seen from the other account's side.
                                    val clickedAccount = allAccounts.find { it.id == clickedAccountId }
                                    if (clickedAccount != null) {
                                        onAccountClick(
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
        }
    }

    val editedTradeId = tradeIdToEdit
    if (editedTradeId != null && tradeRepository != null && cryptoRepository != null) {
        tradeToEdit?.let { trade ->
            TradeEntryDialog(
                accountRepository = accountRepository,
                categoryRepository = categoryRepository,
                personRepository = personRepository,
                currencyRepository = currencyRepository,
                cryptoRepository = cryptoRepository,
                maintenance = maintenance,
                trade = trade,
                feeTransfers = tradeFees,
                onDismiss = { tradeIdToEdit = null },
                onSaved = { refreshTrigger++ },
            )
        }
    }

    LaunchedEffect(breakdownWholeId) {
        val whole = breakdownWholeId
        breakdownEdit =
            if (whole != null && relationshipRepository != null && transferSourceRepository != null) {
                loadBreakdownEdit(relationshipRepository, transactionRepository, transferSourceRepository, whole)
            } else {
                null
            }
    }
    breakdownEdit?.let { edit ->
        if (edit.imported) {
            AlertDialog(
                onDismissRequest = { breakdownWholeId = null },
                title = { Text("Imported breakdown") },
                text = { Text("This breakdown came with an import. Change it at its source and re-import.") },
                confirmButton = { TextButton(onClick = { breakdownWholeId = null }) { Text("OK") } },
            )
        } else {
            BreakdownDialog(
                whole = edit.whole,
                existing = edit.items,
                onDismiss = { breakdownWholeId = null },
                onSave = { items ->
                    try {
                        importEngine.setBreakdown(edit.whole, items, replacing = edit.items.map { it.id })
                    } catch (expected: Exception) {
                        if (expected is kotlinx.coroutines.CancellationException) throw expected
                        // A failed write may have left some of it in place, so a retry must replace what is there now.
                        if (relationshipRepository != null && transferSourceRepository != null) {
                            breakdownEdit =
                                loadBreakdownEdit(relationshipRepository, transactionRepository, transferSourceRepository, edit.whole.id)
                        }
                        throw expected
                    }
                    // Committed: a failed refresh only leaves the list stale, and must not offer a retry that books it again.
                    try {
                        maintenance.refreshMaterializedViews()
                    } catch (expected: Exception) {
                        if (expected is kotlinx.coroutines.CancellationException) throw expected
                        logger.w(expected) { "Refreshing the views after a breakdown failed" }
                    }
                    refreshTrigger++
                    breakdownWholeId = null
                },
            )
        }
    }

    rowToDelete?.let { row ->
        val kindLabel = row.kind.displayLabel().lowercase()
        DestructiveConfirmDialog(
            title = "Delete Transaction",
            targetName = row.description.ifBlank { "this $kindLabel" },
            consequence = "This $kindLabel is removed from every account it touches. Linked fees and relationships go with it.",
            failureMessage = "Failed to delete transaction",
            onConfirm = {
                importEngine.deleteTransaction(row.transactionId)
                maintenance.refreshMaterializedViews()
                refreshTrigger++
                rowToDelete = null
            },
            onDismiss = { rowToDelete = null },
        )
    }

    // Show edit dialog if a transaction is selected for editing
    transactionToEdit?.let { transfer ->
        TransactionEditDialog(
            transaction = transfer,
            accountRepository = accountRepository,
            categoryRepository = categoryRepository,
            currencyRepository = currencyRepository,
            cryptoRepository = cryptoRepository,
            attributeTypeRepository = attributeTypeRepository,
            personRepository = personRepository,
            maintenance = maintenance,
            transactionRepository = transactionRepository,
            relationshipRepository = relationshipRepository,
            onDismiss = { transactionIdToEdit = null },
            onSaved = { refreshTrigger++ },
        )
    }

    // Show edit dialog if an account is selected for editing
    accountToEdit?.let { account ->
        EditAccountDialog(
            account = account,
            accountAttributeRepository = accountAttributeRepository,
            accountRepository = accountRepository,
            attributeTypeRepository = attributeTypeRepository,
            categoryRepository = categoryRepository,
            personRepository = personRepository,
            personAccountOwnershipRepository = personAccountOwnershipRepository,
            holidayCalendarRepository = holidayCalendarRepository,
            // No onSaved refresh needed: allAccounts is collected from a Flow and updates automatically
            onDismiss = { accountToEdit = null },
        )
    }
}

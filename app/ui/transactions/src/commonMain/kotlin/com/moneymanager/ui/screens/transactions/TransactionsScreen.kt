@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.moneymanager.ui.screens.transactions

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.domain.Maintenance
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AssetId
import com.moneymanager.domain.model.AssetIdSerializer
import com.moneymanager.domain.model.ExchangeOrderId
import com.moneymanager.domain.model.TransactionId
import com.moneymanager.domain.model.TransferId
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
import com.moneymanager.presenter.error.rememberFlowAsStateWithSchemaErrorHandling
import com.moneymanager.presenter.transactions.TransactionRange
import com.moneymanager.presenter.transactions.TransactionsEvent
import com.moneymanager.presenter.transactions.presentTransactions
import com.moneymanager.query.TransactionQuery
import com.moneymanager.ui.components.EditAccountDialog
import com.moneymanager.ui.foundation.LocalStartupProbe
import com.moneymanager.ui.foundation.StartupMilestone
import com.moneymanager.ui.foundation.rememberPersistedState
import com.moneymanager.ui.util.ScreenSizeClass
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

    val highlightedTransactionState = remember { mutableStateOf<TransactionId?>(null) }
    val dialogs = remember { TransactionsDialogState() }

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
    val selectedAssetState =
        rememberPersistedState(
            "transactions.asset.${accountId.id}",
            AssetIdSerializer.nullable,
        ) { initialAssetId }
    var selectedAssetId by selectedAssetState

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
    val showExcludedState = rememberPersistedState("transactions.showExcluded", Boolean.serializer()) { false }
    val showExcluded by showExcludedState
    val dateRangeState = rememberPersistedState("transactions.dateRange", TransactionDateRange.serializer()) { TransactionDateRange() }
    var dateRange by dateRangeState
    val showDatesState = rememberSaveable { mutableStateOf(false) }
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

        // Edits (this screen's and the parent's) already refreshed the balances; read the list again from the top.
        var reloadsSeen by remember { mutableStateOf(dialogs.refreshTrigger + externalRefreshTrigger) }
        LaunchedEffect(dialogs.refreshTrigger, externalRefreshTrigger) {
            val requested = dialogs.refreshTrigger + externalRefreshTrigger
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
        if (startupProbe != null) {
            LaunchedEffect(hasLoadedFirstPage) {
                if (hasLoadedFirstPage) startupProbe.reached(StartupMilestone.TRANSACTIONS_READY)
            }
        }

        val screenSizeClass = ScreenSizeClass.fromWidth(maxWidth)

        Column(modifier = Modifier.fillMaxSize()) {
            TransactionsTitleRow(
                account = allAccounts.firstOrNull { it.id == selectedAccountId },
                onBack = onBack,
                onEditAccount = { dialogs.accountToEdit = it },
            )
            TransactionsFilters(
                accountAssets = accountAssets,
                showExcludedState = showExcludedState,
                selectedAssetState = selectedAssetState,
                dateRangeState = dateRangeState,
                showDatesState = showDatesState,
                onRangeChosen = { rangeChosen = true },
            )

            // Transactions Section (70% of screen) - with independent loading
            if (!hasLoadedFirstPage || runningBalances.isEmpty()) {
                TransactionsPlaceholder(
                    isLoading = !hasLoadedFirstPage,
                    hasFailed = model.error != null,
                    isPeriodFiltered = dateRange.isActive,
                    isCurrencyFiltered = selectedAssetId != null,
                )
            } else {
                TransactionsColumnHeader(screenSizeClass)
                OrdersShortcut(exchangeOrderRepository, selectedAccountId, allAccounts, onOrdersClick)
                TransactionsList(
                    model = model,
                    displayedLines = displayedLines,
                    scrollToTransferId = scrollToTransferId,
                    selectedAssetState = selectedAssetState,
                    highlightedTransactionState = highlightedTransactionState,
                    accounts = allAccounts,
                    screenSizeClass = screenSizeClass,
                    actions =
                        TransactionRowActions(
                            onEditClick = { transfer -> dialogs.transactionIdToEdit = transfer.id },
                            onEditTradeClick = { dialogs.tradeIdToEdit = it },
                            onAuditClick = onAuditClick,
                            onDeleteClick = { dialogs.rowToDelete = it },
                            onOrderLinkClick = onOrderLinkClick,
                            loadBreakdown =
                                relationshipRepository?.let { relationships ->
                                    { whole -> breakdownItems(relationships, transactionRepository, whole) }
                                },
                            onBreakDownClick =
                                if (relationshipRepository != null && transferSourceRepository != null) {
                                    { whole -> dialogs.breakdownWholeId = whole }
                                } else {
                                    null
                                },
                            onFeeLinkClick = onFeeLinkClick,
                            onAccountClick = onAccountClick,
                            onAccountIdChange = onAccountIdChange,
                        ),
                )
            }
        }
    }

    TradeEditDialogHost(
        state = dialogs,
        transactionRepository = transactionRepository,
        accountRepository = accountRepository,
        categoryRepository = categoryRepository,
        personRepository = personRepository,
        currencyRepository = currencyRepository,
        cryptoRepository = cryptoRepository,
        tradeRepository = tradeRepository,
        relationshipRepository = relationshipRepository,
        maintenance = maintenance,
    )
    BreakdownDialogHost(dialogs, transactionRepository, relationshipRepository, transferSourceRepository, maintenance)
    DeleteRowDialogHost(dialogs, maintenance)
    TransactionEditDialogHost(
        state = dialogs,
        transactionRepository = transactionRepository,
        accountRepository = accountRepository,
        categoryRepository = categoryRepository,
        currencyRepository = currencyRepository,
        cryptoRepository = cryptoRepository,
        attributeTypeRepository = attributeTypeRepository,
        personRepository = personRepository,
        relationshipRepository = relationshipRepository,
        maintenance = maintenance,
    )

    // Show edit dialog if an account is selected for editing
    dialogs.accountToEdit?.let { account ->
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
            onDismiss = { dialogs.accountToEdit = null },
        )
    }
}

/** Stands in for the list while the first page loads, and says why it is empty. */
@Composable
private fun TransactionsPlaceholder(
    isLoading: Boolean,
    hasFailed: Boolean,
    isPeriodFiltered: Boolean,
    isCurrencyFiltered: Boolean,
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        if (isLoading) {
            CircularProgressIndicator(
                modifier = Modifier.size(36.dp),
                strokeWidth = 3.dp,
            )
        } else {
            Text(
                text =
                    if (hasFailed) {
                        "Couldn't load these transactions."
                    } else if (isPeriodFiltered) {
                        "No transactions in this period."
                    } else if (isCurrencyFiltered) {
                        "No transactions for selected currency."
                    } else {
                        "No transactions yet for this account."
                    },
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

package com.moneymanager.ui

import androidx.compose.runtime.LaunchedEffect
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.moneymanager.ui.navigation.Screen
import com.moneymanager.ui.screens.accounts.AccountsScreen
import com.moneymanager.ui.screens.transactions.AccountTransactionsScreen

/** The account list and one account's transactions. */
internal fun accountEntries(
    entries: EntryProviderScope<NavKey>,
    app: AppNavigationContext,
) {
    val services = app.host.services
    entries.entry<Screen.Accounts>(clazzContentKey = { "Accounts" }) { screen ->
        app.resetViewedIds()
        AccountsScreen(
            accountRepository = services.accounts.accountRepository,
            accountAttributeRepository = services.accounts.accountAttributeRepository,
            attributeTypeRepository = services.transactions.attributeTypeRepository,
            categoryRepository = services.accounts.categoryRepository,
            transactionRepository = services.transactions.transactionRepository,
            personRepository = services.people.personRepository,
            personAccountOwnershipRepository = services.people.personAccountOwnershipRepository,
            maintenance = services.imports.maintenance,
            holidayCalendarRepository = services.settings.holidayCalendarRepository,
            observationRepository = services.transactions.observationRepository,
            scrollToAccountId = screen.scrollToAccountId,
            onAccountClick = { account ->
                // Replace current screen with one that remembers the clicked account
                // so that navigating back will scroll to this account
                app.navigationHistory.replaceCurrentScreen(Screen.Accounts(scrollToAccountId = account.id))
                app.navigationHistory.navigateTo(Screen.AccountTransactions(account.id, account.name))
            },
            onAuditClick = { account ->
                app.navigationHistory.navigateTo(Screen.AccountAuditHistory(account.id, account.name))
            },
            onAccountsMerged = app.reimportOffers.onAccountsMerged,
        )
    }
    entries.entry<Screen.AccountTransactions>(
        clazzContentKey = { "AccountTransactions:${it.accountId}" },
    ) { screen ->
        // Initialize currentlyViewedAccountId when first entering the screen
        LaunchedEffect(screen.accountId) {
            app.viewState.currentlyViewedAccountId = screen.accountId
        }
        AccountTransactionsScreen(
            accountId = app.viewState.currentlyViewedAccountId ?: screen.accountId,
            transactionRepository = services.transactions.transactionRepository,
            accountRepository = services.accounts.accountRepository,
            accountAttributeRepository = services.accounts.accountAttributeRepository,
            categoryRepository = services.accounts.categoryRepository,
            currencyRepository = services.accounts.currencyRepository,
            attributeTypeRepository = services.transactions.attributeTypeRepository,
            personRepository = services.people.personRepository,
            personAccountOwnershipRepository = services.people.personAccountOwnershipRepository,
            holidayCalendarRepository = services.settings.holidayCalendarRepository,
            exchangeOrderRepository = services.transactions.exchangeOrderRepository,
            maintenance = services.imports.maintenance,
            tradeRepository = services.transactions.tradeRepository,
            relationshipRepository = services.transactions.relationshipRepository,
            transferSourceRepository = services.transactions.transferSourceRepository,
            cryptoRepository = services.accounts.cryptoRepository,
            onAccountIdChange = { accountId ->
                app.viewState.currentlyViewedAccountId = accountId
            },
            onAssetIdChange = { assetId ->
                app.viewState.currentlyViewedAssetId = assetId
            },
            onAccountClick = { accountId, accountName, assetId, transferId ->
                app.navigationHistory.navigateTo(
                    Screen.AccountTransactions(
                        accountId = accountId,
                        accountName = accountName,
                        selectedAssetId = assetId,
                        scrollToTransferId = transferId,
                    ),
                )
            },
            onAuditClick = { transferId ->
                app.navigationHistory.navigateTo(Screen.AuditHistory(transferId))
            },
            // Clicking a fee badge jumps to the linked transfer, landing on its
            // (own) account scrolled to it.
            onFeeLinkClick = { transferId ->
                app.onTransferClick(transferId, false)
            },
            onOrdersClick = { accountId, accountName ->
                app.navigationHistory.navigateTo(Screen.ExchangeOrders(accountId, accountName))
            },
            onOrderLinkClick = { orderId ->
                app.navigationHistory.navigateTo(Screen.ExchangeOrderDetail(orderId))
            },
            scrollToTransferId = screen.scrollToTransferId,
            initialAssetId = screen.selectedAssetId,
            externalRefreshTrigger = app.viewState.transactionRefreshTrigger,
            onBack = { app.navigationHistory.navigateBack() },
        )
    }
}

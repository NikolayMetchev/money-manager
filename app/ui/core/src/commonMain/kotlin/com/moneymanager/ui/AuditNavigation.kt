package com.moneymanager.ui

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.moneymanager.database.di.AppServices
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.ApiRequestId
import com.moneymanager.domain.model.ApiSessionId
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.query.TransactionDetailQuery
import com.moneymanager.ui.navigation.NavigationHistory
import com.moneymanager.ui.navigation.Screen
import com.moneymanager.ui.screens.accounts.AccountAuditScreen
import com.moneymanager.ui.screens.accounts.OnAccountsMerged
import com.moneymanager.ui.screens.apistrategy.ApiImportStrategyAuditScreen
import com.moneymanager.ui.screens.categories.CategoryAuditScreen
import com.moneymanager.ui.screens.csvstrategy.CsvImportStrategyAuditScreen
import com.moneymanager.ui.screens.currencies.CurrencyAuditScreen
import com.moneymanager.ui.screens.importdirectory.ImportDirectoryAuditScreen
import com.moneymanager.ui.screens.people.PersonAuditScreen
import com.moneymanager.ui.screens.transactions.TransactionAuditScreen

/** The audit history screens: one per kind of thing the engine records changes to. */
internal fun auditHistoryEntries(
    entries: EntryProviderScope<NavKey>,
    services: AppServices,
    accounts: () -> List<Account>,
    detailQuery: TransactionDetailQuery,
    navigationHistory: NavigationHistory,
    onCsvSourceClick: (CsvImportId, Long) -> Unit,
    onApiSourceClick: (ApiSessionId, ApiRequestId, String) -> Unit,
    onAccountsUnmerged: OnAccountsMerged,
) {
    entries.entry<Screen.AuditHistory> { screen ->
        TransactionAuditScreen(
            transferId = screen.transferId,
            auditRepository = services.audit.auditRepository,
            accountRepository = services.accounts.accountRepository,
            transactionRepository = services.transactions.transactionRepository,
            currentDeviceId = services.deviceId,
            onCsvSourceClick = onCsvSourceClick,
            onApiSourceClick = onApiSourceClick,
            onAccountClick = { accountId ->
                val account = accounts().find { it.id == accountId }
                navigationHistory.navigateTo(
                    Screen.AccountTransactions(
                        accountId = accountId,
                        accountName = account?.name ?: "#${accountId.id}",
                    ),
                )
            },
            observations = { id -> detailQuery.observations(id) },
            onBack = { navigationHistory.navigateBack() },
        )
    }
    entries.entry<Screen.AccountAuditHistory> { screen ->
        AccountAuditScreen(
            accountId = screen.accountId,
            auditRepository = services.audit.auditRepository,
            accountRepository = services.accounts.accountRepository,
            categoryRepository = services.accounts.categoryRepository,
            maintenance = services.imports.maintenance,
            onApiSourceClick = onApiSourceClick,
            onCsvSourceClick = onCsvSourceClick,
            onOwnerClick = { personId ->
                navigationHistory.navigateTo(
                    Screen.PeopleScroll(
                        personId = personId,
                    ),
                )
            },
            onAccountsUnmerged = onAccountsUnmerged,
            onBack = { navigationHistory.navigateBack() },
        )
    }
    entries.entry<Screen.PersonAuditHistory> { screen ->
        PersonAuditScreen(
            personId = screen.personId,
            auditRepository = services.audit.auditRepository,
            personRepository = services.people.personRepository,
            onApiSourceClick = onApiSourceClick,
            onCsvSourceClick = onCsvSourceClick,
            onBack = { navigationHistory.navigateBack() },
        )
    }
    entries.entry<Screen.CurrencyAuditHistory> { screen ->
        CurrencyAuditScreen(
            currencyId = screen.currencyId,
            auditRepository = services.audit.auditRepository,
            currencyRepository = services.accounts.currencyRepository,
            onBack = { navigationHistory.navigateBack() },
        )
    }
    entries.entry<Screen.CategoryAuditHistory> { screen ->
        CategoryAuditScreen(
            categoryId = screen.categoryId,
            auditRepository = services.audit.auditRepository,
            categoryRepository = services.accounts.categoryRepository,
            onBack = { navigationHistory.navigateBack() },
        )
    }
    entries.entry<Screen.ApiStrategyAuditHistory> { screen ->
        ApiImportStrategyAuditScreen(
            strategyId = screen.strategyId,
            auditRepository = services.audit.auditRepository,
            apiImportStrategyRepository = services.imports.apiImportStrategyRepository,
            onBack = { navigationHistory.navigateBack() },
        )
    }
    entries.entry<Screen.CsvStrategyAuditHistory> { screen ->
        CsvImportStrategyAuditScreen(
            strategyId = screen.strategyId,
            auditRepository = services.audit.auditRepository,
            csvImportStrategyRepository = services.imports.csvImportStrategyRepository,
            onBack = { navigationHistory.navigateBack() },
        )
    }
    entries.entry<Screen.ImportDirectoryAuditHistory> { screen ->
        ImportDirectoryAuditScreen(
            directoryId = screen.directoryId,
            auditRepository = services.audit.auditRepository,
            importDirectoryRepository = services.imports.importDirectoryRepository,
            onBack = { navigationHistory.navigateBack() },
        )
    }
}

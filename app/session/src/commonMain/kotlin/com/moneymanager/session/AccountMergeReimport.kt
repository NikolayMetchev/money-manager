package com.moneymanager.session

import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.TransactionId
import kotlinx.coroutines.flow.first

/**
 * The applied, non-ignored files and imported API sessions whose records observe a transaction on one of [accountIds]:
 * what to re-import after a merge or an unmerge of those accounts.
 *
 * A merge moves transactions and their observations onto the surviving account, but writes nothing else: two records of
 * one movement that were booked onto the two accounts stay two transactions on the survivor. Importing their sources
 * again books each record onto the survivor (through the merge's mapping of the old name) and matches every source's
 * records again, which joins such twins into one transaction.
 */
suspend fun SessionImports.findAccountMergeReimport(accountIds: Set<AccountId>): StrategyReimport {
    if (accountIds.isEmpty()) return StrategyReimport(emptyList(), emptySet())
    val transactions = services.transactions
    val touched = mutableSetOf<TransactionId>()
    accountIds.forEach { id ->
        transactions.transactionRepository
            .getTransactionsByAccount(id)
            .first()
            .mapTo(touched) { it.id }
        transactions.tradeRepository
            .getTradesByAccount(id)
            .first()
            .mapTo(touched) { it.id }
    }
    if (touched.isEmpty()) return StrategyReimport(emptyList(), emptySet())

    val csvImports = services.imports.csvImportRepository
    val files =
        csvImports.getAllImports().first().filter { file ->
            file.lastAppliedAt != null &&
                !file.ignored &&
                csvImports.getTransactionsObservedByImport(file.id).any(touched::contains)
        }
    val api = services.imports.apiSessionRepository
    val sessions =
        api
            .getImportedSessionRevisions()
            .mapTo(mutableSetOf()) { it.sessionId }
            .filterTo(mutableSetOf()) { session -> api.getTransactionsObservedBySession(session).any(touched::contains) }
    return StrategyReimport(files, sessions)
}

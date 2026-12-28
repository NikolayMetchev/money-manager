package com.moneymanager.presenter.ledger

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.repository.repositories
import com.moneymanager.domain.model.accounts.AccountCriteria
import com.moneymanager.domain.model.accounts.OwnerRef
import com.moneymanager.presenter.core.PersonChoice
import com.moneymanager.query.PageAnchor
import com.moneymanager.query.TransactionFilter
import com.moneymanager.query.TransactionPosition
import com.moneymanager.query.TransactionQueries
import com.moneymanager.query.TransactionRow

data class AccountBalance(
    val account: String,
    val asset: String,
    val amount: BigDecimal,
)

/** The balances of the accounts shown, and how many the filter by person left out, by why. */
data class AccountBalances(
    val rows: List<AccountBalance>,
    val ownerless: Int,
    val othersOwned: Int,
)

data class TransactionSummary(
    val id: Long,
    val date: String,
    val descriptions: List<String>,
)

/** The plain list pages, over `app/query`, which does the reading. */
class LedgerPages(
    private val database: LedgerDatabase,
) {
    private val accountQueries = database.repositories.accounts
    private val transactionQueries = TransactionQueries(database)

    suspend fun people(): List<PersonChoice> =
        database.repositories.people
            .people()
            .map { PersonChoice(it.id, it.name, it.favourite) }

    suspend fun accounts(): List<AccountBalance> = accountBalances(emptySet()).rows

    suspend fun accountBalances(owners: Set<Long>): AccountBalances {
        val snapshot = accountQueries.snapshot()
        val selected = snapshot.filter(AccountCriteria(owners = owners.mapTo(mutableSetOf()) { OwnerRef.Id(it) }))
        val rows =
            selected.flatMap { entry ->
                entry.balances.map { AccountBalance(entry.account.name, it.asset.symbol, it.value) }
            }
        val shown = selected.mapTo(mutableSetOf()) { it.account.key }
        val [ownerless, others] =
            snapshot.accounts
                .filter { it.comparison == null && it.account.key !in shown }
                .partition { it.owners.isEmpty() }
        return AccountBalances(rows, ownerless.size, others.size)
    }

    suspend fun transactions(account: String): List<TransactionSummary> {
        val keys =
            accountQueries
                .snapshot()
                .accounts
                .filter { it.comparison == null && it.account.name == account }
                .map { it.account.key }
        val rows =
            keys.flatMap { key ->
                val filter = TransactionFilter(account = key)
                var anchor: PageAnchor = PageAnchor.Newest
                buildList {
                    do {
                        val page = transactionQueries.page(filter, PAGE, anchor)
                        addAll(page.rows)
                        val older: TransactionPosition? = page.older
                        if (older != null) anchor = PageAnchor.Older(older)
                    } while (older != null)
                }
            }
        val descriptions =
            rows
                .map { it.id }
                .chunked(PAGE)
                .flatMap {
                    database.read.queriesQueries
                        .recordDescriptions(it)
                        .awaitAsList()
                }.groupBy({ it.transaction_id }, { it.description })
        // Two accounts can share a name, so their lists are put together again.
        return rows
            .distinctBy { it.id }
            .sortedWith(compareByDescending<TransactionRow> { it.date }.thenByDescending { it.time }.thenByDescending { it.id })
            .map { row -> TransactionSummary(row.id, row.date, descriptions[row.id].orEmpty().filter { it.isNotBlank() }) }
    }

    private companion object {
        const val PAGE = 500
    }
}

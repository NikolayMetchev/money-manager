package com.moneymanager.pages.ledger

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.queries.AccountCriteria
import com.moneymanager.core.queries.AccountQueries
import com.moneymanager.core.queries.OwnerRef
import com.moneymanager.core.queries.PageAnchor
import com.moneymanager.core.queries.SetupQueries
import com.moneymanager.core.queries.TransactionFilter
import com.moneymanager.core.queries.TransactionPosition
import com.moneymanager.core.queries.TransactionQueries
import com.moneymanager.core.queries.TransactionRow
import com.moneymanager.pages.frame.PageRef
import com.moneymanager.pages.frame.PersonChoice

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

/** The pages of the ledger slice. */
data class LedgerAccount(
    val account: String,
) : PageRef

data class TransactionSummary(
    val id: Long,
    val date: String,
    val descriptions: List<String>,
)

/** The plain list pages, over `core/queries`, which does the reading. */
class LedgerPages(
    private val database: MoneyManagerDatabase,
) {
    private val accountQueries = AccountQueries(database)
    private val transactionQueries = TransactionQueries(database)

    suspend fun people(): List<PersonChoice> = SetupQueries(database).people().map { PersonChoice(it.id, it.name, it.favourite) }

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
                .flatMap { database.queriesQueries.recordDescriptions(it).awaitAsList() }
                .groupBy({ it.transaction_id }, { it.description })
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

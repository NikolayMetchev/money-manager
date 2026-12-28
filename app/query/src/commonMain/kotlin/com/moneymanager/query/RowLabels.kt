package com.moneymanager.query

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.repository.repositories
import com.moneymanager.domain.model.accounts.Amount

/** What the rows of one part of a list say beyond their amounts. */
internal class RowLabels(
    val categories: Map<Long, CategoryName>,
    val refunds: Set<Long>,
    /** Our own accounts among those of the rows: with people chosen, theirs. */
    private val own: Set<Long>,
) {
    fun changes(legs: List<LegLine>): List<Amount> =
        legs
            .filter { it.account.linkedId() in own }
            .groupBy { it.asset }
            .map { [asset, mine] -> Amount(asset, mine.sumOfAmounts()) }
            .filter { it.value.compareTo(BigDecimal.ZERO) != 0 }

    fun isExchange(legs: List<LegLine>): Boolean {
        val changes = changes(legs)
        return changes.any { it.value > BigDecimal.ZERO } && changes.any { it.value < BigDecimal.ZERO }
    }

    companion object {
        suspend fun of(
            database: LedgerDatabase,
            transactions: List<Long>,
            legs: Map<Long, List<LegLine>>,
            people: Set<Long>,
        ): RowLabels {
            val queries = database.read.transactionsQueries
            val accounts =
                legs.values
                    .flatten()
                    .mapNotNull { it.account.linkedId() }
                    .toSet()
            return RowLabels(
                queries
                    .categoriesOfTransactions(transactions)
                    .awaitAsList()
                    .associate { it.transaction_id to CategoryName(it.id, it.name) },
                queries.refundsAmong(transactions).awaitAsList().toSet(),
                if (people.isEmpty()) {
                    database.repositories.accounts.ownAccountsAmong(accounts)
                } else {
                    database.repositories.accounts
                        .accountsOwnedBy(people)
                },
            )
        }
    }
}

internal fun List<LegLine>.sumOfAmounts(): BigDecimal = fold(BigDecimal.ZERO) { total, leg -> total + leg.amount }

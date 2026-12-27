package com.moneymanager.query

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.repository.repositories
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.domain.model.accounts.AccountName
import com.moneymanager.domain.model.setup.withAllIn

/** What of a [TransactionFilter] the date index can't answer, asked of one batch of the list at a time. */
internal class TransactionMatching private constructor(
    private val database: LedgerDatabase,
    private val filter: TransactionFilter,
    /** The accounts of the people asked for. */
    private val owned: Set<Long>,
    /** The category asked for and those below it. */
    private val categories: Set<Long>,
) {
    /** The amount that the text is, which is then found too. */
    private val amountTyped = typedSize(filter.text)

    suspend fun keep(positions: List<TransactionPosition>): List<TransactionPosition> {
        if (positions.isEmpty()) return positions
        var kept = positions.map { it.id }.toSet()
        val queries = database.read.transactionsQueries
        if (filter.text.isNotBlank()) {
            val named = kept.narrowedBy { queries.transactionsMatchingText(it, filter.text.trim()).awaitAsList() }
            kept = named + ofAmount(kept - named)
        }
        filter.source?.let { source ->
            kept = kept.narrowedBy { queries.transactionsOfSource(it, source).awaitAsList() }
        }
        filter.attribute?.let { attribute ->
            kept =
                kept.narrowedBy { queries.transactionsWithAttribute(it, attribute.name, attribute.value.trim()).awaitAsList() }
        }
        filter.category?.let { category ->
            val given =
                kept
                    .chunked(IN_LIMIT)
                    .flatMap { queries.categoriesOfTransactions(it).awaitAsList() }
                    .associate { it.transaction_id to it.id }
            kept =
                when (category) {
                    CategoryFilter.None -> kept - given.keys
                    is CategoryFilter.Of -> kept.filterTo(mutableSetOf()) { given[it] in categories }
                }
        }
        if (filter.people.isNotEmpty() || filter.atLeast != null || filter.atMost != null) {
            val legs = legLines(database, kept.toList())
            kept = kept.filterTo(mutableSetOf()) { fits(legs[it].orEmpty()) }
        }
        return positions.filter { it.id in kept }
    }

    /** Those of which an amount is the one that was typed, of the asset asked for if one is. */
    private suspend fun ofAmount(ids: Set<Long>): Set<Long> {
        val size = amountTyped ?: return emptySet()
        return legLines(database, ids.toList())
            .filterValues { legs ->
                legs.any { (filter.asset == null || it.asset.key == filter.asset) && it.amount.abs().compareTo(size) == 0 }
            }.keys
    }

    private fun fits(legs: List<LegLine>): Boolean {
        val person = filter.people.isEmpty() || legs.any { it.account.linkedId() in owned }
        val asked = filter.atLeast != null || filter.atMost != null
        val amount =
            !asked ||
                legs.any { leg ->
                    val size = leg.amount.abs()
                    (filter.asset == null || leg.asset.key == filter.asset) &&
                        (filter.atLeast == null || size >= filter.atLeast) &&
                        (filter.atMost == null || size <= filter.atMost)
                }
        return person && amount
    }

    private suspend fun Set<Long>.narrowedBy(query: suspend (List<Long>) -> List<Long>): Set<Long> =
        chunked(IN_LIMIT).flatMapTo(mutableSetOf()) { query(it) }

    companion object {
        /** Null if the filter needs no narrowing. */
        suspend fun of(
            database: LedgerDatabase,
            filter: TransactionFilter,
        ): TransactionMatching? {
            if (!filter.narrows) return null
            val owned = if (filter.people.isEmpty()) emptySet() else database.repositories.accounts.accountsOwnedBy(filter.people)
            val wanted = (filter.category as? CategoryFilter.Of)?.category
            val categories =
                wanted?.let {
                    database.repositories.categories
                        .nodes()
                        .withAllIn(it)
                }
            return TransactionMatching(database, filter, owned, categories.orEmpty())
        }
    }
}

internal fun AccountName.linkedId(): Long? = (key as? AccountKey.Linked)?.id

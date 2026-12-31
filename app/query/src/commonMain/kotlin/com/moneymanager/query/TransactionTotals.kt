package com.moneymanager.query

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.feeAccountsInForce
import com.moneymanager.database.repository.repositories
import com.moneymanager.domain.model.accounts.AssetKey
import com.moneymanager.domain.model.accounts.AssetName

/** What came in and went out in one asset. */
data class Total(
    val asset: AssetName,
    val cameIn: BigDecimal,
    val wentOut: BigDecimal,
)

/** Everything that fits a filter: how many, and what they come to, counted as Spending does. */
data class TransactionTotals(
    val count: Int,
    val totals: List<Total>,
)

/** Every transaction that fits, newest first, a batch at a time. */
private suspend fun TransactionQueries.everyFitting(
    filter: TransactionFilter,
    matching: TransactionMatching?,
    batch: suspend (List<Long>) -> Unit,
) {
    var position = TransactionQueries.NEWEST
    while (true) {
        val read = older(filter, position, IN_LIMIT)
        val kept = matching?.keep(read) ?: read
        if (kept.isNotEmpty()) batch(kept.map { it.id })
        if (read.size < IN_LIMIT) return
        position = read.last()
    }
}

/** Every transaction that fits [filter], also those never scrolled to, so that all of them can be chosen. */
suspend fun TransactionQueries.ids(filter: TransactionFilter = TransactionFilter()): Set<Long> =
    database.transactionWithResult {
        val fitting = mutableSetOf<Long>()
        if (!filter.notCounted) everyFitting(filter, TransactionMatching.of(database, filter)) { fitting += it }
        fitting
    }

/** The records of each of [transactions], so that all of them can be changed at once. */
suspend fun TransactionQueries.records(transactions: Set<Long>): Map<Long, List<Long>> =
    database.read.ledgerQueries
        .matchedRecords()
        .awaitAsList()
        .filter { it.transaction_id in transactions }
        .groupBy({ it.transaction_id }, { it.record_id })

/** All that fits [filter], also what was never scrolled to. What didn't happen is counted as one, and adds nothing. */
suspend fun TransactionQueries.totals(filter: TransactionFilter = TransactionFilter()): TransactionTotals =
    database.transactionWithResult {
        if (filter.notCounted) return@transactionWithResult TransactionTotals(0, emptyList())
        val matching = TransactionMatching.of(database, filter)
        val own =
            if (filter.people.isEmpty()) {
                database.repositories.accounts.ownAccounts()
            } else {
                database.repositories.accounts
                    .accountsOwnedBy(filter.people)
            }
        val fees = database.feeAccountsInForce().values.toSet()
        val assets = mutableMapOf<AssetKey, AssetName>()
        val cameIn = mutableMapOf<AssetKey, BigDecimal>()
        val wentOut = mutableMapOf<AssetKey, BigDecimal>()
        var resolvedRefunds: Set<Long>? = null
        var count = 0
        everyFitting(filter, matching) { ids ->
            count += ids.size
            val refunds =
                resolvedRefunds ?: database.read.queriesQueries
                    .everyRefund()
                    .awaitAsList()
                    .toSet()
                    .also { resolvedRefunds = it }
            val voids =
                database.read.queriesQueries
                    .transactionsByIds(ids)
                    .awaitAsList()
                    .filter { it.void_reason.isNotEmpty() }
                    .mapTo(mutableSetOf()) { it.id }
            for ([transaction, legs] in legLines(database, ids)) {
                if (transaction in voids) continue
                legs.forEach { assets[it.asset.key] = it.asset }
                val counted = legs.map { CountedAmount(it.account.linkedId(), it.asset.key, it.amount) }
                for ([asset, change] in moved(counted, own, fees)) {
                    addSpent(change, transaction in refunds, asset, cameIn, wentOut)
                }
            }
        }
        TransactionTotals(
            count,
            (cameIn.keys + wentOut.keys)
                .map { Total(assets.getValue(it), cameIn[it] ?: BigDecimal.ZERO, wentOut[it] ?: BigDecimal.ZERO) }
                .sortedBy { it.asset.symbol },
        )
    }

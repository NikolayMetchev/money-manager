package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull

// What one transaction refunds and what category it shows, for a save that asks it of thousands: each answer costs what
// that transaction has, not what the database holds. They say the same as the views of Categories.sq.

/** The purchase that the transaction refunds, if it refunds one. */
suspend fun LedgerDatabase.purchaseOf(transaction: Long): Long? {
    if (!read.categoriesQueries.mayRefund(transaction).awaitAsOne()) return null
    return read.categoriesQueries
        .purchaseTransaction(transaction)
        .awaitAsOneOrNull()
        ?.purchase_id
}

/** The transactions that refund this one. */
suspend fun LedgerDatabase.refundsOf(purchase: Long): List<Long> =
    read.categoriesQueries
        .refundCandidates(purchase)
        .awaitAsList()
        .sorted()
        .filter { purchaseOf(it) == purchase }

/** The category that the transaction shows: its own, else for a refund that of its [purchase]. */
internal suspend fun LedgerDatabase.categoryShown(
    transaction: Long,
    purchase: Long?,
): Long? {
    val chosen =
        read.categoriesQueries.categoryChoice(transaction).awaitAsOneOrNull()
            ?: purchase?.let { read.categoriesQueries.categoryChoice(it).awaitAsOneOrNull() }
    val category = chosen?.takeIf { it.has_category == 1L }?.category_id ?: return null
    return read.categoriesQueries
        .categoryById(category)
        .awaitAsOneOrNull()
        ?.id
}

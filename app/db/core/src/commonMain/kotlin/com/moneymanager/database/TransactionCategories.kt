package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.sql.MoneyManagerDatabase

// What one transaction refunds and what category it shows, for a save that asks it of thousands: each answer costs what
// that transaction has, not what the database holds. They say the same as the views of Categories.sq.

/** The purchase that the transaction refunds, if it refunds one. */
suspend fun MoneyManagerDatabase.purchaseOf(transaction: Long): Long? {
    if (!categoriesQueries.mayRefund(transaction).awaitAsOne()) return null
    return categoriesQueries.purchaseTransaction(transaction).awaitAsOneOrNull()?.purchase_id
}

/** The transactions that refund this one. */
suspend fun MoneyManagerDatabase.refundsOf(purchase: Long): List<Long> =
    categoriesQueries
        .refundCandidates(purchase)
        .awaitAsList()
        .sorted()
        .filter { purchaseOf(it) == purchase }

/** The category that the transaction shows: its own, else for a refund that of its [purchase]. */
internal suspend fun MoneyManagerDatabase.categoryShown(
    transaction: Long,
    purchase: Long?,
): Long? {
    val chosen =
        categoriesQueries.categoryChoice(transaction).awaitAsOneOrNull()
            ?: purchase?.let { categoriesQueries.categoryChoice(it).awaitAsOneOrNull() }
    val category = chosen?.takeIf { it.has_category == 1L }?.category_id ?: return null
    return categoriesQueries.categoryById(category).awaitAsOneOrNull()?.id
}

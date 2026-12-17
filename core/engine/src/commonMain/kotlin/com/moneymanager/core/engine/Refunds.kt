package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.core.db.sql.MoneyManagerDatabase

/** Uses an explicit decision first, otherwise resolves a uniquely identified purchase. */
suspend fun MoneyManagerDatabase.purchaseForRefund(recordId: Long): Long? {
    val queries = this.categoriesQueries
    val decision = queries.decidedPurchase(recordId).awaitAsOneOrNull()
    if (decision != null) return decision.purchase_record_id.takeIf { decision.refund == 1L }
    return queries.purchaseCandidates(recordId).awaitAsList().singleOrNull()
}

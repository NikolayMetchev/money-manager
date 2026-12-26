package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.model.ChangeStamp

/** Uses an explicit decision first, otherwise resolves a uniquely identified purchase. */
suspend fun MoneyManagerDatabase.purchaseForRefund(recordId: Long): Long? {
    val queries = this.categoriesQueries
    val decision = queries.decidedPurchase(recordId).awaitAsOneOrNull()
    if (decision != null) return decision.purchase_record_id.takeIf { decision.refund == 1L }
    return queries.purchaseCandidates(recordId).awaitAsList().singleOrNull()
}

/**
 * Says that the event of [refund] refunds the event of [purchase], or that it doesn't. It changes no balance: both events
 * happened, and both count. The person has the last word over what a source says.
 */
suspend fun MoneyManagerDatabase.decideRefund(
    refund: Long,
    purchase: Long,
    refunds: Boolean,
    at: ChangeStamp,
): Long {
    require(refund != purchase) { "An event can't refund itself" }
    return decideShown(at, listOf(refund, purchase)) { change ->
        newDecision(change, refund).also { this.categoriesQueries.saveRefundDecision(it, purchase, if (refunds) 1L else 0L) }
    }
}

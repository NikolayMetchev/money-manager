package com.moneymanager.importer

import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.writer.write
import com.moneymanager.domain.model.ChangeStamp

/**
 * Says that the event of [refund] refunds the event of [purchase], or that it doesn't. It changes no balance: both events
 * happened, and both count. The person has the last word over what a source says.
 */
suspend fun LedgerDatabase.decideRefund(
    refund: Long,
    purchase: Long,
    refunds: Boolean,
    at: ChangeStamp,
): Long {
    require(refund != purchase) { "An event can't refund itself" }
    return decideShown(at, listOf(refund, purchase)) { change ->
        newDecision(change, refund).also { this.write.categoriesQueries.saveRefundDecision(it, purchase, if (refunds) 1L else 0L) }
    }
}

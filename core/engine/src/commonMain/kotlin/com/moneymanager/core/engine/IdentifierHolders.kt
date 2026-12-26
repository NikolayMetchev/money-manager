package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.model.AccountIdentifier

/**
 * The account, other than [besides], that already has [identifier], however it is written. Null if there is none, or if
 * several accounts can have it, as they can the last digits of a card.
 */
suspend fun MoneyManagerDatabase.accountWithIdentifier(
    identifier: AccountIdentifier,
    besides: Long,
): Long? {
    val reported = identifier.reportedIdentifier()
    if (reported.shareable) return null
    val merges = activeMerges()
    return accountPagesQueries
        .accountsWithIdentifier(reported.type, reported.value)
        .awaitAsList()
        .map { followEntityMerge(it, merges) }
        .firstOrNull { it != besides }
}

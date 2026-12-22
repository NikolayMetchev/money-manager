package com.moneymanager.core.db

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.core.db.sql.MoneyManagerDatabase

/**
 * Where the fees charged to each account go, with every account as it is after merges. An account keeps its own fee account
 * when others are merged into it. If it has none, it uses the one of the first of them that has.
 */
suspend fun MoneyManagerDatabase.feeAccountsInForce(): Map<Long, Long> {
    val merges = entitiesQueries.activeMerges().awaitAsList().associate { it.entity_id to it.into_entity_id }

    fun survivor(id: Long): Long = generateSequence(id) { merges[it] }.take(merges.size + 1).last()
    val [merged, own] = entitiesQueries.feeAccountLinks().awaitAsList().partition { it.account_id in merges }
    val inForce = mutableMapOf<Long, Long>()
    for (link in own + merged) {
        val account = survivor(link.account_id)
        val fees = survivor(link.fee_account_id)
        if (account != fees && account !in inForce) inForce[account] = fees
    }
    return inForce
}

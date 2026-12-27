package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsList

/**
 * Where the fees charged to each account go, with every account as it is after merges. An account keeps its own fee account
 * when others are merged into it. If it has none, it uses the one of the first of them that has.
 */
suspend fun LedgerDatabase.feeAccountsInForce(): Map<Long, Long> {
    val merges = mergesInForce()
    val links =
        read.entitiesQueries
            .feeAccountLinks()
            .awaitAsList()
            .map { it.account_id to it.fee_account_id }
    return links
        .map { [account, fees] -> account to survivorOf(fees, merges) }
        // A link to what has since become the account itself says nothing.
        .filter { [account, fees] -> survivorOf(account, merges) != fees }
        .ownFirst(merges)
}

/**
 * The location of each account that has one, with every account as it is after merges: its own, else that of one merged
 * into it.
 */
suspend fun LedgerDatabase.accountLocationsInForce(): Map<Long, Long> =
    read.settingsQueries
        .accountLocations()
        .awaitAsList()
        .map { it.account_id to it.holiday_calendar_id }
        .ownFirst(mergesInForce())

/** The entity that [id] is now, after the merges in force. */
fun survivorOf(
    id: Long,
    merges: Map<Long, Long>,
): Long = generateSequence(id) { merges[it] }.take(merges.size + 1).last()

/**
 * What an entity has only one of, for the entity it is now: what the one that stays has, else what the first merged into it
 * has.
 */
fun <T> List<Pair<Long, T>>.ownFirst(merges: Map<Long, Long>): Map<Long, T> {
    val [merged, own] = sortedBy { it.first }.partition { it.first in merges }
    val inForce = mutableMapOf<Long, T>()
    for ([id, value] in own + merged) {
        val survivor = survivorOf(id, merges)
        if (survivor !in inForce) inForce[survivor] = value
    }
    return inForce
}

private suspend fun LedgerDatabase.mergesInForce(): Map<Long, Long> =
    read.entitiesQueries
        .activeMerges()
        .awaitAsList()
        .associate { it.entity_id to it.into_entity_id }

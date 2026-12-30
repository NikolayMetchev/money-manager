package com.moneymanager.query

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.database.LedgerDatabase

class AccountsQueries(
    private val database: LedgerDatabase,
) {
    suspend fun unlinkedLegs(name: String): List<UnlinkedLeg> =
        database.read.accountPagesQueries
            .unlinkedCountedLegs(name)
            .awaitAsList()
            .map { UnlinkedLeg(it.asset, it.asset_id, it.amount, it.transaction_id) }

    suspend fun unlinkedRecords(name: String): Map<Long, List<Long>> =
        database.read.accountPagesQueries
            .recordsOnUnlinkedAccount(name)
            .awaitAsList()
            .groupBy({ it.transaction_id }, { it.record_id })

    suspend fun throughCount(account: Long): Int =
        database.read.accountPagesQueries
            .transactionsThroughAccount(account)
            .awaitAsList()
            .size

    suspend fun accountAliases(): List<NamedId> =
        database.read.accountPagesQueries
            .everyAccountName()
            .awaitAsList()
            .map { NamedId(it.entity_id, it.name) }

    suspend fun setAsideCount(account: Long): Int =
        database.read.accountPagesQueries
            .setAsideOfAccount(account)
            .awaitAsList()
            .map { it.record }
            .distinct()
            .size

    suspend fun accountNames(): List<NamedId> =
        database.read.queriesQueries
            .allAccountNames()
            .awaitAsList()
            .map { NamedId(it.id, it.name) }
}

data class NamedId(
    val id: Long,
    val name: String,
)

data class UnlinkedLeg(
    val asset: String,
    val assetId: Long?,
    val amount: String,
    val transaction: Long,
)

package com.moneymanager.query

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.database.LedgerDatabase

/** How much a database holds. Accounts, people and assets that were merged into another aren't counted. */
data class LedgerCounts(
    val accounts: Long,
    val people: Long,
    val assets: Long,
    val transactions: Long,
    val sources: Long,
    val strategies: Long,
    val connections: Long,
    val folders: Long,
)

data class LedgerStatus(
    /** The wizard was finished or skipped. */
    val setUp: Boolean,
    val counts: LedgerCounts,
)

class StatusQueries(
    private val database: LedgerDatabase,
) {
    suspend fun status(): LedgerStatus =
        database.transactionWithResult {
            val queries = database.read.queriesQueries
            val merged =
                database.read.entitiesQueries
                    .activeMerges()
                    .awaitAsList()
                    .mapTo(mutableSetOf()) { it.entity_id }
            val removedOnly =
                database.read.entitiesQueries
                    .removedOnlyAccounts()
                    .awaitAsList()
                    .toSet()
            val counts = queries.ledgerCounts().awaitAsOne()
            LedgerStatus(
                database.read.settingsQueries
                    .setupWizardCompleted()
                    .awaitAsOne(),
                LedgerCounts(
                    accounts =
                        queries
                            .allAccountNames()
                            .awaitAsList()
                            .count { it.id !in merged && it.id !in removedOnly }
                            .toLong(),
                    people =
                        queries
                            .everyPerson()
                            .awaitAsList()
                            .count { it.id !in merged }
                            .toLong(),
                    assets =
                        queries
                            .everyAsset()
                            .awaitAsList()
                            .count { it.id !in merged }
                            .toLong(),
                    transactions = counts.transactions,
                    sources = counts.sources,
                    strategies = counts.strategies,
                    connections = counts.connections,
                    folders = counts.folders,
                ),
            )
        }
}

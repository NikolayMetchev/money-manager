package com.moneymanager.query

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.database.LedgerDatabase

data class ChangeSummary(
    val id: Long,
    val happenedAt: String,
    /** What the device that made it is called. */
    val device: String,
    val decisions: Long,
    val sources: Long,
    /** The names of the files and connections that caused it. */
    val sourceNames: List<String>,
)

data class EntityChange(
    val entity: Long,
    /** Null once the entity is gone. */
    val name: String?,
    /** ACCOUNT, PERSON or ASSET; null once it is gone. */
    val kind: String?,
    val added: Boolean,
    val label: String,
    val value: String,
)

data class ChangeDetail(
    /** The transactions it made, including ones that are gone since. */
    val made: List<Long>,
    /** The transactions it altered, including ones that are gone since. */
    val transactions: List<Long>,
    val entities: List<EntityChange>,
)

/** A transaction as it stood before a change altered it, as the text the engine kept. */
data class TransactionChange(
    val change: Long,
    val happenedAt: String,
    val before: String,
)

/** The History place: what changed, when and why? */
class HistoryQueries(
    private val database: LedgerDatabase,
) {
    suspend fun lastChange(): Long =
        database.read.ledgerQueries
            .lastChange()
            .awaitAsOne()

    /**
     * Newest first, up to [limit] changes before the one with id [before]. Only those later than the one with id [after]:
     * what was done here since the copy in the cloud agreed.
     */
    suspend fun changes(
        limit: Int,
        before: Long = Long.MAX_VALUE,
        after: Long = 0,
    ): List<ChangeSummary> {
        require(limit in 1..IN_LIMIT) { "A page holds between 1 and $IN_LIMIT changes, not $limit" }
        return database.transactionWithResult {
            val queries = database.read.queriesQueries
            val changes = queries.changeList(before, after, limit.toLong()).awaitAsList()
            val places = database.sourcePlacings()
            val names =
                queries
                    .changeSourceNames(changes.map { it.id })
                    .awaitAsList()
                    .filter { it.name.isNotEmpty() }
                    .groupBy({ it.change_id }, { places[it.source_id].orEmpty().displayName(it.name) })
            changes.map {
                ChangeSummary(it.id, it.happened_at, it.device, it.decisions, it.sources, names[it.id].orEmpty())
            }
        }
    }

    suspend fun change(id: Long): ChangeDetail =
        database.transactionWithResult {
            ChangeDetail(
                database.read.queriesQueries
                    .changeTransactionsMade(id)
                    .awaitAsList(),
                database.read.queriesQueries
                    .changeTransactions(id)
                    .awaitAsList(),
                database.read.queriesQueries
                    .changeEntities(id)
                    .awaitAsList()
                    .map(EntityChangeMapper::map),
            )
        }

    suspend fun transaction(id: Long): List<TransactionChange> =
        database.read.queriesQueries
            .transactionChanges(id)
            .awaitAsList()
            .map(TransactionChangeMapper::map)
}

package com.moneymanager.query

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.sql.read.ledger.ItemOutcomes
import com.moneymanager.database.sql.read.ledger.RowOutcomes
import tech.mappie.api.ObjectMappie

/** A payment that a row or an item is part of. */
data class FatePayment(
    val transaction: Long,
    val date: String,
    val description: String,
    /** Who else says it, besides the source that was asked about. */
    val alsoSaidBy: List<String>,
)

/** One record of an event that isn't counted. */
data class WaitingRecord(
    val source: String,
    val date: String,
    val description: String,
    /** Each amount as it was written, with its asset. */
    val amounts: List<String>,
)

/** Why a record isn't counted, with every record of its event. */
data class FateWaiting(
    val reason: String,
    val records: List<WaitingRecord>,
)

data class FateEntity(
    val id: Long,
    val name: String,
    /** ACCOUNT, PERSON or ASSET. */
    val kind: String,
)

/**
 * What became of one row of a file or one item of a download. Nothing at all means that the strategy left it out, or made
 * nothing of it.
 */
data class Fate(
    val payments: List<FatePayment> = emptyList(),
    val waiting: List<FateWaiting> = emptyList(),
    /** Why it couldn't be read. */
    val unread: List<String> = emptyList(),
    /** What it says something about, where it names nothing more. */
    val entities: List<FateEntity> = emptyList(),
    /** Exchange orders that it lists. */
    val orders: List<Long> = emptyList(),
) {
    val nothing: Boolean get() = payments.isEmpty() && waiting.isEmpty() && unread.isEmpty() && entities.isEmpty() && orders.isEmpty()
}

private class Outcome(
    val record: Long,
    val transaction: Long,
    val setAside: String,
)

private object RowOutcomeRowMapper : ObjectMappie<RowOutcomes, Outcome>() {
    override fun map(from: RowOutcomes): Outcome =
        mapping {
            Outcome::transaction fromProperty RowOutcomes::transaction_id
        }
}

private object ItemOutcomeRowMapper : ObjectMappie<ItemOutcomes, Outcome>() {
    override fun map(from: ItemOutcomes): Outcome =
        mapping {
            Outcome::transaction fromProperty ItemOutcomes::transaction_id
        }
}

/** The fate of the row [row] of [sheet] of [source], which couldn't be read for [error] if that isn't empty. */
internal suspend fun LedgerDatabase.rowFate(
    source: Long,
    sheet: Long,
    row: Long,
    error: String,
): Fate {
    val queries = read.queriesQueries
    val outcomes =
        queries.rowOutcomes(source, sheet, row).awaitAsList().map(RowOutcomeRowMapper::map)
    val entities = queries.rowEntities(source, sheet, row).awaitAsList().map(RowEntityMapper::map)
    val orders = queries.rowOrders(source, sheet, row).awaitAsList()
    return fate(source, outcomes, entities, orders, listOfNotNull(error.ifEmpty { null }))
}

/** The fate of the item at [path] of the answer to [request], of the download [source]. */
internal suspend fun LedgerDatabase.itemFate(
    source: Long,
    request: Long,
    path: String,
): Fate {
    val queries = read.queriesQueries
    val outcomes = queries.itemOutcomes(request, path).awaitAsList().map(ItemOutcomeRowMapper::map)
    val entities = queries.itemEntities(request, path).awaitAsList().map(ItemEntityMapper::map)
    val orders = queries.itemOrders(request, path).awaitAsList()
    val unread = queries.itemErrors(request, path).awaitAsList()
    return fate(source, outcomes, entities, orders, unread)
}

private suspend fun LedgerDatabase.fate(
    source: Long,
    outcomes: List<Outcome>,
    entities: List<FateEntity>,
    orders: List<Long>,
    unread: List<String>,
): Fate {
    val sources = SourceQueries(this)
    val payments =
        outcomes.map { it.transaction }.filter { it != 0L }.distinct().mapNotNull { id ->
            val transaction = read.ledgerQueries.transaction(id).awaitAsOneOrNull() ?: return@mapNotNull null
            val others =
                read.ledgerQueries
                    .transactionRecords(id)
                    .awaitAsList()
                    .map { it.source_id }
                    .filter { it != source }
                    .distinct()
                    .map { sources.require(it).called() }
            FatePayment(id, transaction.event_date, transaction.description, others.distinct())
        }
    val waiting =
        outcomes
            .filter { it.setAside.isNotEmpty() && it.transaction == 0L }
            .map { outcome -> outcome.setAside to read.queriesQueries.eventRecords(outcome.record).awaitAsList() }
            .distinct()
            .map { [reason, records] -> FateWaiting(reason, waitingRecords(records)) }
    return Fate(payments, waiting, unread, entities, orders)
}

internal suspend fun LedgerDatabase.waitingRecords(records: List<Long>): List<WaitingRecord> {
    val sources = SourceQueries(this)
    val lines =
        read.queriesQueries
            .questionLines(records)
            .awaitAsList()
            .groupBy { it.record_id }
    return read.queriesQueries.questionRecords(records).awaitAsList().map { record ->
        WaitingRecord(
            sources.require(record.source_id).called(),
            record.event_date,
            record.description,
            lines[record.id]
                .orEmpty()
                .filter { it.standing == "OWN" }
                .map { "${it.amount} ${it.symbol ?: it.asset}" },
        )
    }
}

/** What a source is called: a file's or a connection's name. */
internal fun SourceSummary.called(): String = name.ifEmpty { if (kind == SourceKind.TYPED) "Typed by you" else "An erased source" }

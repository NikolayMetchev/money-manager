package com.moneymanager.query

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.CategoryChange
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.TransactionVersion
import com.moneymanager.database.transactionVersionOf
import com.moneymanager.database.transactionVersions
import kotlinx.serialization.json.Json

/** What caused a change, to filter by. */
enum class CauseFilter { SOURCES, BY_HAND, APP }

/** Which changes of History are shown. Zero and empty mean any. */
data class ChangeFilter(
    /** Only what a person typed, decided, edited, removed, restored or undid. */
    val mine: Boolean = false,
    val cause: CauseFilter? = null,
    val device: Long = 0,
    val source: Long = 0,
    /** An account, person or asset. */
    val entity: Long = 0,
    val category: Long = 0,
    /** The first day, as `2026-07-01`. */
    val from: String = "",
    /** The day after the last one. */
    val until: String = "",
)

enum class ChangedSourceKind { FILE, DOWNLOAD, TYPED }

data class ChangedSource(
    val source: Long,
    val act: SourceAct,
    /** Empty for what a person typed. */
    val name: String,
    val kind: ChangedSourceKind,
)

/** One decision, with what it settles. */
data class DecisionMade(
    val decision: Long,
    val facts: Set<String>,
    /** The category that it gave, or empty. */
    val category: String,
)

data class ChangedEntityFact(
    val entity: Long,
    /** ACCOUNT, PERSON or ASSET; null once it is gone. */
    val kind: String?,
    /** Its name now, or else the last one that it was shown by. */
    val name: String,
    val added: Boolean,
    val fact: String,
    val label: String,
    val value: String,
    /** For a merge, the name of what it was merged into. */
    val intoName: String = "",
)

/** The one payment that a change made or altered. */
data class OnePayment(
    val transaction: Long,
    val description: String,
)

/** All that a line of History is worded from. */
data class ChangeFacts(
    val id: Long,
    val happenedAt: String,
    val deviceId: Long,
    val device: String,
    val sources: List<ChangedSource>,
    /** The sources that have been erased since, or that the change erased (`ERASED`), by what it did to them. */
    val erased: Map<String, Long>,
    val decisions: List<DecisionMade>,
    val withdrawn: Long,
    val made: Long,
    val altered: Long,
    /** The payments that it removed. */
    val gone: Long,
    /** What it did to accounts, people and assets, if no file or download caused it. Only the first of them. */
    val entities: List<ChangedEntityFact>,
    val categories: List<CategoryChange>,
    /** Which category each of [categories] is of. */
    val categoryIds: List<Long>,
    /** The version of the app that worked everything out again, if one did. */
    val version: String?,
    /** The change that it undid. */
    val undid: Long?,
    /** The change that undid it, unless that has been undone itself. */
    val undoneBy: Long?,
    val payment: OnePayment?,
)

/** A payment as it was before a change and as that change left it. Null [after] means that it was removed. */
data class AlteredPayment(
    val transaction: Long,
    val before: TransactionVersion,
    val after: TransactionVersion?,
)

data class MadeLeg(
    val account: String,
    val accountId: Long?,
    val asset: String,
    val amount: String,
)

data class MadePayment(
    val transaction: Long,
    val date: String,
    val description: String,
    val legs: List<MadeLeg>,
)

/** A device that made a change. */
data class ChangeDevice(
    val id: Long,
    val name: String,
)

/** How many facts about accounts are read for one line: more than any line says. */
private const val FACTS_OF_A_LINE = 40L

private val categoryJson = Json { ignoreUnknownKeys = true }

/** The History place: all changes, and what one of them did. */
class ChangeQueries(
    private val database: LedgerDatabase,
) {
    /** Newest first, up to [limit] changes before the one with id [before]. */
    suspend fun before(
        filter: ChangeFilter,
        limit: Int,
        before: Long = Long.MAX_VALUE,
    ): List<ChangeFacts> =
        database.transactionWithResult {
            val headers =
                database.read.historyQueries
                    .changesBefore(
                        before = before,
                        from_date = filter.from,
                        until_date = filter.untilOrEnd(),
                        mine = filter.mine.asLong(),
                        cause = filter.causeNumber(),
                        device = filter.device,
                        source = filter.source,
                        entity = filter.entity,
                        category = filter.category,
                        size = limit.toLong(),
                    ).awaitAsList()
                    .map { Header(it.id, it.happened_at, it.device_id, it.device) }
            facts(headers)
        }

    /** Newest first, the up to [limit] changes that follow the one with id [after]. */
    suspend fun after(
        filter: ChangeFilter,
        limit: Int,
        after: Long,
    ): List<ChangeFacts> =
        database.transactionWithResult {
            val headers =
                database.read.historyQueries
                    .changesAfter(
                        after = after,
                        from_date = filter.from,
                        until_date = filter.untilOrEnd(),
                        mine = filter.mine.asLong(),
                        cause = filter.causeNumber(),
                        device = filter.device,
                        source = filter.source,
                        entity = filter.entity,
                        category = filter.category,
                        size = limit.toLong(),
                    ).awaitAsList()
                    .map { Header(it.id, it.happened_at, it.device_id, it.device) }
            facts(headers.asReversed())
        }

    suspend fun matching(filter: ChangeFilter): Long =
        database.read.historyQueries
            .changesMatching(
                from_date = filter.from,
                until_date = filter.untilOrEnd(),
                mine = filter.mine.asLong(),
                cause = filter.causeNumber(),
                device = filter.device,
                source = filter.source,
                entity = filter.entity,
                category = filter.category,
            ).awaitAsOne()

    suspend fun total(): Long =
        database.read.historyQueries
            .changeCount()
            .awaitAsOne()

    /** The months that have a change, as `2026-07`, the newest first. */
    suspend fun months(): List<String> =
        database.read.historyQueries
            .changeMonths()
            .awaitAsList()

    /** The accounts, people and assets that were deleted or merged away, by the name that each had. */
    suspend fun goneEntities(): List<Pair<Long, String>> =
        database.read.historyQueries
            .goneEntities()
            .awaitAsList()
            .filter { it.name.isNotEmpty() }
            .map { it.entity_id to it.name }

    suspend fun removedCategories(): List<Pair<Long, String>> =
        database.read.historyQueries
            .removedCategories()
            .awaitAsList()
            .map { it.id to it.name }

    suspend fun devices(): List<ChangeDevice> =
        database.read.historyQueries
            .changeDevices()
            .awaitAsList()
            .map { ChangeDevice(it.id, it.name) }

    /** The changes with these ids that there are, in no particular order. */
    suspend fun changes(ids: List<Long>): List<ChangeFacts> =
        database.transactionWithResult {
            facts(
                ids.chunked(IN_LIMIT).flatMap { some ->
                    database.read.historyQueries
                        .changesById(some)
                        .awaitAsList()
                        .map { Header(it.id, it.happened_at, it.device_id, it.device) }
                },
            )
        }

    /** What [change] altered, each payment before and after it. All of them, so it can take seconds. */
    suspend fun altered(change: Long): List<AlteredPayment> =
        database.transactionWithResult {
            database.read.historyQueries.changeVersions(change).awaitAsList().map { row ->
                val after =
                    row.after.takeIf { it.isNotEmpty() }?.let(::transactionVersionOf)
                        ?: if (row.exists_now) database.transactionVersions(row.transaction_id).now else null
                AlteredPayment(row.transaction_id, transactionVersionOf(row.before), after)
            }
        }

    /** The newest [limit] payments that [change] made and that are still there, narrowed to an account and to words. */
    suspend fun made(
        change: Long,
        limit: Int,
        account: Long = 0,
        search: String = "",
    ): List<MadePayment> =
        database.transactionWithResult {
            val rows =
                database.read.historyQueries
                    .changeMade(change = change, account = account, search = search.trim(), size = limit.toLong())
                    .awaitAsList()
            val legs =
                rows
                    .map { it.id }
                    .chunked(IN_LIMIT)
                    .flatMap {
                        database.read.historyQueries
                            .madeLegs(it)
                            .awaitAsList()
                    }.groupBy({ it.transaction_id }, { MadeLeg(it.account, it.account_id, it.asset, it.amount) })
            rows.map { MadePayment(it.id, it.event_date, it.description, legs[it.id].orEmpty()) }
        }

    /** The accounts that [change] altered a payment of, by name. */
    suspend fun accounts(change: Long): List<Pair<Long, String>> =
        database.read.historyQueries
            .changeAccountNames(change)
            .awaitAsList()
            .map { it.account_id to it.name }

    private class Header(
        val id: Long,
        val happenedAt: String,
        val deviceId: Long,
        val device: String,
    )

    private suspend fun facts(headers: List<Header>): List<ChangeFacts> {
        val queries = database.read.historyQueries
        val ids = headers.map { it.id }
        val places = database.sourcePlacings()
        val sources =
            ids
                .chunked(IN_LIMIT)
                .flatMap { queries.lineSources(it).awaitAsList() }
                .groupBy({ it.change_id }, { row ->
                    ChangedSource(
                        row.source_id,
                        SourceAct.entries.firstOrNull { it.name == row.action } ?: SourceAct.OTHER,
                        places[row.source_id].orEmpty().displayName(row.name),
                        when {
                            row.is_file -> ChangedSourceKind.FILE
                            row.is_download -> ChangedSourceKind.DOWNLOAD
                            else -> ChangedSourceKind.TYPED
                        },
                    )
                })
        val erased = ids.chunked(IN_LIMIT).flatMap { queries.lineErased(it).awaitAsList() }.groupBy { it.change_id }
        val decisions = ids.chunked(IN_LIMIT).flatMap { queries.lineDecisions(it).awaitAsList() }.groupBy { it.change_id }
        val withdrawn =
            ids
                .chunked(IN_LIMIT)
                .flatMap { queries.lineWithdrawals(it).awaitAsList() }
                .associate { it.change_id to it.withdrawn }
        val counts = ids.chunked(IN_LIMIT).flatMap { queries.lineCounts(it).awaitAsList() }.associateBy { it.id }
        val categories = ids.chunked(IN_LIMIT).flatMap { queries.lineCategories(it).awaitAsList() }.groupBy { it.change_id }
        val versions =
            ids
                .chunked(IN_LIMIT)
                .flatMap { queries.lineVersions(it).awaitAsList() }
                .associate { it.change_id to it.version }
        // Two lists of ids in one query, so half as many in each.
        val undos = ids.chunked(IN_LIMIT / 2).flatMap { queries.lineUndos(it).awaitAsList() }.distinct()
        val undid = undos.associate { it.change_id to it.undone_change_id }
        val undone = undos.filterNot { it.taken_back }.associate { it.undone_change_id to it.change_id }
        return headers.map { header ->
            val id = header.id
            val own = sources[id].orEmpty()
            val count = counts.getValue(id)
            val payments = count.made + count.altered
            ChangeFacts(
                id,
                header.happenedAt,
                header.deviceId,
                header.device,
                own,
                erased[id].orEmpty().associate { it.action to it.sources },
                decisions[id].orEmpty().groupBy { it.decision_id }.map { [decision, rows] ->
                    DecisionMade(
                        decision,
                        rows.map { it.fact }.filter { it.isNotEmpty() }.toSet(),
                        rows.first().category,
                    )
                },
                withdrawn[id] ?: 0,
                count.made,
                count.altered,
                count.gone,
                if (own.none { it.kind != ChangedSourceKind.TYPED }) entities(id) else emptyList(),
                categories[id].orEmpty().map { categoryJson.decodeFromString<CategoryChange>(it.content) },
                categories[id].orEmpty().map { it.category_id },
                versions[id],
                undid[id],
                undone[id],
                if (payments == 1L) onePayment(id) else null,
            )
        }
    }

    private suspend fun entities(change: Long): List<ChangedEntityFact> {
        val rows =
            database.read.historyQueries
                .lineEntities(change, FACTS_OF_A_LINE)
                .awaitAsList()
        if (rows.isEmpty()) return emptyList()
        val names = mutableMapOf<Long, String>()

        suspend fun nameOf(entity: Long): String =
            names.getOrPut(entity) {
                database.read.historyQueries
                    .entityNameWas(entity)
                    .awaitAsOneOrNull()
                    .orEmpty()
            }
        return rows.map { row ->
            ChangedEntityFact(
                row.entity_id,
                row.kind,
                row.entity_name ?: nameOf(row.entity_id),
                row.action == "ADDED",
                row.fact,
                row.label,
                row.value_,
                if (row.fact == "MERGED_INTO") {
                    row.value_
                        .toLongOrNull()
                        ?.let { nameOf(it) }
                        .orEmpty()
                } else {
                    ""
                },
            )
        }
    }

    private suspend fun onePayment(change: Long): OnePayment? {
        val row =
            database.read.historyQueries
                .onePayment(change)
                .awaitAsOneOrNull() ?: return null
        val description = row.description ?: row.content.takeIf { it.isNotEmpty() }?.let { transactionVersionOf(it).description }
        return OnePayment(row.transaction_id, description.orEmpty())
    }
}

private fun Boolean.asLong(): Long = if (this) 1 else 0

private fun ChangeFilter.causeNumber(): Long = cause?.let { it.ordinal + 1L } ?: 0

private fun ChangeFilter.untilOrEnd(): String = until.ifEmpty { "9999" }

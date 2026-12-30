package com.moneymanager.query

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.TransactionVersion
import com.moneymanager.database.VersionKept
import com.moneymanager.database.transactionVersions
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A row of a file as it is read at a place: each cell under the name of its column. */
data class PlacedRow(
    val sheet: Long,
    val row: Long,
    /** Names and values, in the order of the columns. A column without a name has an empty one. */
    val cells: List<PlacedCell>,
    /** Why it couldn't be read, or empty. */
    val error: String,
    val outcomes: List<RowOutcome>,
)

data class PlacedCell(
    val column: Long,
    val name: String,
    val value: String,
)

/** A row among its neighbours. */
data class RowAt(
    val source: SourceSummary,
    val row: PlacedRow,
    /** How many rows its sheet has. */
    val count: Long,
    val previous: RowPosition?,
    val next: RowPosition?,
    val fate: Fate,
)

/** One field of an item of a download. */
data class ItemField(
    val name: String,
    val value: String,
    /** It was read for this line. */
    val used: Boolean,
)

/** An item of an answer among its neighbours. */
data class ItemAt(
    val url: String,
    val request: Long,
    /** Where it is in the answer. */
    val path: String,
    /** Which of the items of its list it is, counted from 1, and how many there are. */
    val number: Int,
    val count: Int,
    val previous: String?,
    val next: String?,
    val fields: List<ItemField>,
    val fate: Fate,
)

enum class SourceAct { ADDED, REMOVED, RESTORED, READ_AGAIN, OTHER }

/** A file or connection that a change touched. */
data class TouchedSource(
    val act: SourceAct,
    val name: String,
    /** A record of the transaction is from it. */
    val ofThis: Boolean,
)

/** Who or what made a change. */
data class ChangeCause(
    val change: Long,
    val happenedAt: String,
    val device: String,
    /** The files and connections it touched, and what it did to each. Empty if a person only decided something. */
    val sources: List<TouchedSource>,
    val decisions: Long,
)

enum class Changed { DATE, DESCRIPTION, AMOUNT, HAPPENED, CATEGORY }

/** What one change altered in one fact. [account] names the leg of an amount. */
data class Difference(
    val what: Changed,
    val account: String,
    val before: String,
    val after: String,
)

/** A file that something was counted from, with a line of it. The name is empty once the file is erased. */
data class CopiedLine(
    val source: Long,
    val name: String,
    val line: Long,
)

data class HistoryEntry(
    val cause: ChangeCause,
    /** This change made the transaction. */
    val made: Boolean,
    val differences: List<Difference>,
    /** The transaction as this change left it, or as it found it if it took it away. */
    val whole: WholeVersion?,
    /** What this change started to count from a comparison. */
    val copied: List<CopiedLine> = emptyList(),
)

/** A transaction as it was at one time. */
data class WholeVersion(
    val date: String,
    val description: String,
    /** Why it didn't happen, or null. */
    val didNotHappen: String?,
    val category: String,
    /** What each account gave or got, as "Everyday account" and "-47.30 GBP". */
    val amounts: List<Pair<String, String>>,
    /** The source and the description of each record. */
    val records: List<Pair<String, String>>,
)

/** What took the place of a transaction that is gone. */
data class GonePayment(
    val title: String,
    val date: String,
    /** The change that took it away. */
    val change: ChangeCause,
    /** The payments that its records are part of now. */
    val replacedBy: List<FatePayment>,
    /** Why its records aren't counted. */
    val waiting: List<FateWaiting>,
)

/** Where one fact of an account, a person or an asset was read. */
data class FactPlace(
    val source: SourceSummary,
    /** The cells of a file that were read, by row. */
    val cells: Map<RowPosition, Set<Long>>,
    /** The items of a download that it was read from, with the fields that were used marked. */
    val items: List<ItemAt>,
)

/** One fact of an entity that was added or removed. */
data class EntityFactChange(
    val entity: Long,
    val added: Boolean,
    /** As `entity_history.fact` names it, such as `OWNER`. */
    val fact: String,
    val label: String,
    val value: String,
    /** What the entity is called, or was. */
    val entityName: String,
    /** What [value] is called, where it is the id of another entity or of a location. */
    val valueName: String,
)

/** One change in the history of an entity. */
data class EntityHistoryEntry(
    val cause: ChangeCause,
    /** This change made the entity. */
    val made: Boolean,
    val facts: List<EntityFactChange>,
)

/** An entity and those merged into it, whose history is one. */
data class EntityHistory(
    val entities: Set<Long>,
    val entries: List<EntityHistoryEntry>,
)

/** What the pages of Why and History read, beyond [DetailQueries]. */
class WhyQueries(
    private val database: LedgerDatabase,
) {
    private val sources = SourceQueries(database)

    /** The distinct source rows and response items that contributed to a transaction. */
    suspend fun transactionSpots(transaction: Long): List<Pair<Long, SourceSpot>> =
        database.transactionWithResult {
            val reads = database.read.transactionsQueries
            reads.transactionSourceRows(transaction).awaitAsList().map {
                it.source_id to SourceSpot.Row(RowPosition(it.sheet, it.row_number))
            } +
                reads
                    .transactionSourcePaths(transaction)
                    .awaitAsList()
                    .map {
                        it.source_id to SourceSpot.Item(it.request_id, itemPath(it.path).ifEmpty { "$" })
                    }.distinct()
        }

    /** The row at [at] of a file, with the rows before and after it. Null if the source has no such row. */
    suspend fun row(
        source: Long,
        at: RowPosition,
    ): RowAt? =
        database.transactionWithResult {
            val queries = database.read.queriesQueries
            val found =
                sources.rows(source, 1, RowPosition(at.sheet, at.row - 1)).singleOrNull { it.sheet == at.sheet && it.row == at.row }
                    ?: return@transactionWithResult null
            val names =
                database.read.filesQueries
                    .columns(source, at.sheet)
                    .awaitAsList()
                    .associate { it.column_number to it.name }
            val cells =
                queries.rowCellsForLine(source, at.sheet, at.row).awaitAsList().map {
                    PlacedCell(it.column_number, names[it.column_number].orEmpty(), it.cell_text)
                }
            RowAt(
                sources.require(source),
                PlacedRow(found.sheet, found.row, cells, found.error.orEmpty(), found.outcomes),
                queries.sourceRowCount(source, at.sheet).awaitAsOne(),
                queries.sourceRowsBefore(source, at.sheet, at.row, 1).awaitAsList().singleOrNull()?.let {
                    RowPosition(it.sheet, it.row_number)
                },
                sources.rows(source, 1, at).singleOrNull()?.let { RowPosition(it.sheet, it.row) },
                database.rowFate(source, at.sheet, at.row, found.error.orEmpty()),
            )
        }

    /** Up to [before] rows before [at], the row itself, and up to [after] after it. */
    suspend fun around(
        source: Long,
        at: RowPosition,
        before: Int,
        after: Int,
    ): List<SourceRowEntry> =
        database.transactionWithResult {
            val earlier =
                database.read.queriesQueries
                    .sourceRowsBefore(source, at.sheet, at.row, before + 1L)
                    .awaitAsList()
            val from = earlier.getOrNull(before)?.let { RowPosition(it.sheet, it.row_number) } ?: RowPosition(-1, -1)
            sources.rows(source, minOf(earlier.size, before) + 1 + after, from)
        }

    /** What became of the transaction [transaction]. Null if it is still there, or was never there. */
    suspend fun gone(transaction: Long): GonePayment? =
        database.transactionWithResult {
            val versions = database.transactionVersions(transaction)
            val removal = versions.kept.firstOrNull() ?: return@transactionWithResult null
            if (versions.now != null) return@transactionWithResult null
            val records = removal.before.records.map { it.id }
            val now =
                database.read.queriesQueries
                    .whereRecordsAre(records)
                    .awaitAsList()
            val payments =
                now.map { it.transaction_id }.filter { it != 0L && it != transaction }.distinct().mapNotNull { id ->
                    val found =
                        database.read.ledgerQueries
                            .transaction(id)
                            .awaitAsOneOrNull() ?: return@mapNotNull null
                    FatePayment(id, found.event_date, found.description, emptyList())
                }
            val waiting =
                now
                    .filter { it.set_aside.isNotEmpty() && it.transaction_id == 0L }
                    .map {
                        it.set_aside to
                            database.read.queriesQueries
                                .eventRecords(it.record_id)
                                .awaitAsList()
                    }.distinct()
                    .map { [reason, event] -> FateWaiting(reason, database.waitingRecords(event)) }
            val ours = removal.before.records.mapTo(mutableSetOf()) { it.sourceId }
            GonePayment(
                removal.before.description,
                removal.before.date,
                cause(removal.change, ours),
                payments,
                waiting,
            )
        }

    /** The items of a download that a line was read from, with the fields that were used marked. */
    suspend fun items(line: Long): List<ItemAt> =
        database.transactionWithResult {
            database.read.queriesQueries
                .itemsForLine(line)
                .awaitAsList()
                .groupBy { it.request_id to itemPath(it.path).ifEmpty { "$" } }
                .mapNotNull { [place, paths] ->
                    val [request, path] = place
                    item(request, path, paths.map { it.path }.toSet())
                }
        }

    /** The item at [path] of the answer to [request], with the fields at [used] marked. Null if there is none. */
    suspend fun item(
        request: Long,
        path: String,
        used: Set<String> = emptySet(),
    ): ItemAt? =
        database.transactionWithResult {
            val answer =
                database.read.queriesQueries
                    .answerOfRequest(request)
                    .awaitAsOneOrNull() ?: return@transactionWithResult null
            val json = Json.parseToJsonElement(answer.json)
            val item = json.at(path) ?: return@transactionWithResult null
            // The last place in a list is what moves from one item to the next.
            val list = path.substringBeforeLast('[', "")
            val index = if (path.endsWith(']')) path.substringAfterLast('[').dropLast(1).toIntOrNull() else null
            val count = if (index == null) 1 else (json.at(list) as? JsonArray)?.size ?: 1
            val number = index ?: 0
            ItemAt(
                answer.url,
                request,
                path,
                number + 1,
                count,
                if (index != null && index > 0) "$list[${index - 1}]" else null,
                if (index != null && index + 1 < count) "$list[${index + 1}]" else null,
                item.fields(path, used),
                database.itemFate(answer.source_id, request, path),
            )
        }

    /** Where the fact [fact] of an entity was read. Null if it is gone. */
    suspend fun factPlace(fact: Long): FactPlace? =
        database.transactionWithResult {
            val queries = database.read.accountPagesQueries
            val source = queries.sourceOfFact(fact).awaitAsOneOrNull() ?: return@transactionWithResult null
            val cells =
                queries
                    .factCells(fact)
                    .awaitAsList()
                    .groupBy { RowPosition(it.sheet, it.row_number) }
                    .mapValues { [_, of] -> of.map { it.column_number }.toSet() }
            val items =
                queries
                    .factPaths(fact)
                    .awaitAsList()
                    .groupBy { it.request_id to itemPath(it.path).ifEmpty { "$" } }
                    .mapNotNull { [place, paths] ->
                        val [request, path] = place
                        item(request, path, paths.map { it.path }.toSet())
                    }
            FactPlace(sources.require(source), cells, items)
        }

    /** Every change that added or removed a fact of [entity] or of one merged into it, newest first. */
    suspend fun entityHistory(entity: Long): EntityHistory =
        database.transactionWithResult {
            val queries = database.read.accountPagesQueries
            val merges =
                database.read.entitiesQueries
                    .activeMerges()
                    .awaitAsList()
                    .associate { it.entity_id to it.into_entity_id }

            fun survivor(id: Long) = generateSequence(id) { merges[it] }.take(merges.size + 1).last()
            val target = survivor(entity)
            val members = listOf(target) + merges.keys.filter { survivor(it) == target }
            val rows = queries.entityHistoryRows(members, members.map { it.toString() }).awaitAsList()
            val saidBy =
                rows
                    .map { it.id }
                    .chunked(IN_LIMIT)
                    .flatMap { queries.entityHistorySources(it).awaitAsList() }
                    .toSet()
            val calendars =
                database.read.settingsQueries
                    .holidayCalendars()
                    .awaitAsList()
                    .associate { it.id.toString() to it.name }
            val names = mutableMapOf<Long, String>()

            suspend fun named(id: Long): String =
                names.getOrPut(id) {
                    database.read.entitiesQueries
                        .entityName(id)
                        .awaitAsOneOrNull()
                        ?: database.read.historyQueries
                            .entityNameWas(id)
                            .awaitAsOneOrNull()
                        ?: "Something that is gone"
                }
            val made = mutableMapOf<Long, Long>()
            // The oldest first name of each is the change that made it.
            for (row in rows) if (row.fact == "SHOWN_NAME") made[row.entity_id] = row.change_id
            val entries =
                rows.groupBy { it.change_id }.map { [change, ofChange] ->
                    val facts =
                        ofChange.map { row ->
                            val valueName =
                                when (row.fact) {
                                    "OWNER", "NOT_OWNER", "MERGED_INTO", "FEE_ACCOUNT" -> {
                                        row.value_
                                            .toLongOrNull()
                                            ?.let { named(it) }
                                            .orEmpty()
                                    }

                                    "LOCATION" -> {
                                        calendars[row.value_].orEmpty()
                                    }

                                    else -> {
                                        ""
                                    }
                                }
                            EntityFactChange(
                                row.entity_id,
                                row.action == "ADDED",
                                row.fact,
                                row.label,
                                row.value_,
                                named(row.entity_id),
                                valueName,
                            )
                        }
                    EntityHistoryEntry(cause(change, saidBy), made[target] == change, facts)
                }
            EntityHistory(members.toSet(), entries)
        }

    /** Every change that made or altered a transaction, newest first, with what each altered. */
    suspend fun history(transaction: Long): List<HistoryEntry> =
        database.transactionWithResult {
            val versions = database.transactionVersions(transaction)
            val made =
                database.read.queriesQueries
                    .changeThatMade(transaction)
                    .awaitAsList()
                    .singleOrNull()
            // Each kept state is what a change found: what it left is what the next newer change found, or the present.
            val after = listOf(versions.now) + versions.kept.map { it.before }
            val ours =
                (versions.kept.map { it.before } + listOfNotNull(versions.now)).flatMap { it.records }.mapTo(mutableSetOf()) { it.sourceId }
            val names = ours.associateWith { sources.require(it).name.ifEmpty { "Typed or erased" } }
            val altered =
                versions.kept.mapIndexed { index, kept: VersionKept ->
                    HistoryEntry(
                        cause(kept.change, ours),
                        kept.change == made,
                        differences(kept.before, after[index]),
                        (after[index] ?: kept.before).whole(names),
                        copied(kept.change, transaction),
                    )
                }
            if (made == null || altered.any { it.cause.change == made }) {
                altered
            } else {
                val first = versions.kept.lastOrNull()?.before ?: versions.now
                altered + HistoryEntry(cause(made, ours), true, emptyList(), first?.whole(names), copied(made, transaction))
            }
        }

    private suspend fun copied(
        change: Long,
        transaction: Long,
    ): List<CopiedLine> =
        database.read.queriesQueries
            .changeCopiedLines(change, transaction)
            .awaitAsList()
            .map { CopiedLine(it.source_id, sources.require(it.source_id).name, it.line_id) }

    private suspend fun cause(
        change: Long,
        ours: Set<Long>,
    ): ChangeCause {
        val queries = database.read.queriesQueries
        val header = queries.changeHeader(change).awaitAsOneOrNull()
        val places = database.sourcePlacings()
        return ChangeCause(
            change,
            header?.happened_at.orEmpty(),
            header?.device.orEmpty(),
            queries
                .changeSourceActions(change)
                .awaitAsList()
                .filter { it.name.isNotEmpty() }
                .map { source ->
                    TouchedSource(
                        SourceAct.entries.firstOrNull { it.name == source.action } ?: SourceAct.OTHER,
                        places[source.source_id].orEmpty().displayName(source.name),
                        source.source_id in ours,
                    )
                }.sortedByDescending { it.ofThis },
            header?.decisions ?: 0,
        )
    }
}

private fun differences(
    before: TransactionVersion,
    after: TransactionVersion?,
): List<Difference> {
    if (after == null) return emptyList()
    val found = mutableListOf<Difference>()

    fun compare(
        what: Changed,
        old: String,
        new: String,
        account: String = "",
    ) {
        if (old != new) found += Difference(what, account, old, new)
    }
    compare(Changed.DATE, before.date, after.date)
    compare(Changed.DESCRIPTION, before.description, after.description)
    compare(Changed.HAPPENED, before.void.orEmpty(), after.void.orEmpty())
    compare(Changed.CATEGORY, before.category.orEmpty().joinToString(" / "), after.category.orEmpty().joinToString(" / "))
    val old = before.amounts()
    val new = after.amounts()
    for (key in (old.keys + new.keys)) {
        compare(Changed.AMOUNT, old[key].orEmpty(), new[key].orEmpty(), key)
    }
    return found
}

private fun TransactionVersion.whole(sourceNames: Map<Long, String>): WholeVersion =
    WholeVersion(
        date,
        description,
        void,
        category.orEmpty().joinToString(" / "),
        legs
            .groupBy { it.account.orEmpty() to it.asset.orEmpty() }
            .map { [key, legs] ->
                val [account, asset] = key
                val total = legs.fold(BigDecimal.ZERO) { sum, leg -> sum + BigDecimal(leg.amount) }.toString()
                account to "${trimmed(total)} $asset"
            },
        records.map { sourceNames[it.sourceId].orEmpty() to it.description },
    )

/** What each account gave or got of each asset, as "47.30 GBP". */
private fun TransactionVersion.amounts(): Map<String, String> =
    legs
        .groupBy { it.account.orEmpty() to it.asset.orEmpty() }
        .map { [key, legs] ->
            val [account, asset] = key
            val total = legs.fold(BigDecimal.ZERO) { sum, leg -> sum + BigDecimal(leg.amount) }.toString()
            "$account $asset".trim() to "${trimmed(total)} $asset"
        }.toMap()

private fun trimmed(amount: String): String = if ('.' in amount && 'E' !in amount) amount.trimEnd('0').trimEnd('.') else amount

/** The item that a value was read from: up to the last place in a list, or the whole response. */
internal fun itemPath(path: String): String {
    val end = path.lastIndexOf(']')
    return if (end < 0) "" else path.substring(0, end + 1)
}

private val STEP = Regex("""[^.\[\]$]+|\[\d+]""")

private fun JsonElement.at(path: String): JsonElement? =
    STEP.findAll(path).fold(this as JsonElement?) { element, step ->
        val name = step.value
        when (element) {
            is JsonArray -> {
                name
                    .removePrefix("[")
                    .removeSuffix("]")
                    .toIntOrNull()
                    ?.let(element::getOrNull)
            }

            is JsonObject -> {
                element[name]
            }

            else -> {
                null
            }
        }
    }

private fun JsonElement.fields(
    path: String,
    used: Set<String>,
): List<ItemField> {
    val found = mutableListOf<ItemField>()

    fun walk(
        element: JsonElement,
        name: String,
        full: String,
    ) {
        when (element) {
            is JsonObject -> element.forEach { [key, child] -> walk(child, joined(name, key), joined(full, key)) }
            is JsonArray -> element.forEachIndexed { index, child -> walk(child, "$name[$index]", "$full[$index]") }
            JsonNull -> Unit
            is JsonPrimitive -> found += ItemField(name, element.content, full in used)
        }
    }
    walk(this, "", path)
    return found
}

private fun joined(
    path: String,
    key: String,
): String = if (path.isEmpty()) key else "$path.$key"

package com.moneymanager.core.queries

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.TransactionVersion
import com.moneymanager.core.db.VersionKept
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.db.transactionVersions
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
)

/** One field of an item of a download. */
data class ItemField(
    val name: String,
    val value: String,
    /** It was read for this line. */
    val used: Boolean,
)

data class ItemAt(
    val url: String,
    val fields: List<ItemField>,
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

data class HistoryEntry(
    val cause: ChangeCause,
    /** This change made the transaction. */
    val made: Boolean,
    val differences: List<Difference>,
)

/** What the pages of Why and History read, beyond [DetailQueries]. */
class WhyQueries(
    private val database: MoneyManagerDatabase,
) {
    private val sources = SourceQueries(database)

    /** The row at [at] of a file, with the rows before and after it. Null if the source has no such row. */
    suspend fun row(
        source: Long,
        at: RowPosition,
    ): RowAt? =
        database.transactionWithResult {
            val queries = database.queriesQueries
            val found =
                sources.rows(source, 1, RowPosition(at.sheet, at.row - 1)).singleOrNull { it.sheet == at.sheet && it.row == at.row }
                    ?: return@transactionWithResult null
            val names =
                database.filesQueries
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
            )
        }

    /** The item of a download that a line was read from, with the fields that were used marked. */
    suspend fun item(line: Long): List<ItemAt> =
        database.queriesQueries
            .itemsForLine(line)
            .awaitAsList()
            .groupBy { it.url to itemPath(it.path) }
            .map { [place, paths] ->
                val [url, path] = place
                val used = paths.map { it.path }.toSet()
                val item = Json.parseToJsonElement(paths.first().json).at(path)
                ItemAt(url, item?.fields(path, used).orEmpty())
            }

    /** Every change that made or altered a transaction, newest first, with what each altered. */
    suspend fun history(transaction: Long): List<HistoryEntry> =
        database.transactionWithResult {
            val versions = database.transactionVersions(transaction)
            val made =
                database.queriesQueries
                    .changeThatMade(transaction)
                    .awaitAsList()
                    .singleOrNull()
            // Each kept state is what a change found: what it left is what the next newer change found, or the present.
            val after = listOf(versions.now) + versions.kept.map { it.before }
            val ours =
                (versions.kept.map { it.before } + listOfNotNull(versions.now)).flatMap { it.records }.mapTo(mutableSetOf()) { it.sourceId }
            val altered =
                versions.kept.mapIndexed { index, kept: VersionKept ->
                    HistoryEntry(cause(kept.change, ours), kept.change == made, differences(kept.before, after[index]))
                }
            if (made == null || altered.any { it.cause.change == made }) {
                altered
            } else {
                altered + HistoryEntry(cause(made, ours), true, emptyList())
            }
        }

    private suspend fun cause(
        change: Long,
        ours: Set<Long>,
    ): ChangeCause {
        val queries = database.queriesQueries
        val header = queries.changeHeader(change).awaitAsOneOrNull()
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
                        source.name,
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

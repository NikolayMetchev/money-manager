package com.moneymanager.presenter.imports

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.apiimporter.DownloadedItem
import com.moneymanager.apiimporter.downloadedItems
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.query.RowFilter
import com.moneymanager.query.SourceSpot
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** One item of a download with what became of it. */
data class ItemLine(
    /** Its place among all the items, counted from 1. */
    val number: Int,
    /** The request that it was answered to. */
    val request: String,
    val requestId: Long,
    val path: String,
    /** What it says, as names with their values. */
    val says: String,
    val became: String,
    /** The payment it became, if it is one. */
    val transaction: Long?,
    val unread: Boolean,
)

/** What became of one place in one response. */
private class Outcomes(
    val payments: Map<Pair<Long, String>, Long>,
    val waiting: Map<Pair<Long, String>, String>,
    val unread: Map<Pair<Long, String>, String>,
    val orders: Set<Pair<Long, String>>,
    val facts: Set<Pair<Long, String>>,
)

private suspend fun LedgerDatabase.outcomes(source: Long): Outcomes =
    transactionWithResult {
        val records = read.queriesQueries.itemPayments(source).awaitAsList()
        Outcomes(
            records.filter { it.transaction_id != 0L }.associate { (it.request_id to it.path) to it.transaction_id },
            records.filter { it.set_aside.isNotEmpty() }.associate { (it.request_id to it.path) to it.set_aside },
            read.queriesQueries
                .itemsUnread(source)
                .awaitAsList()
                .associate { (it.request_id to it.path) to it.reason },
            read.queriesQueries
                .itemsThatAreOrders(source)
                .awaitAsList()
                .mapTo(mutableSetOf()) { it.request_id to it.json_path },
            read.queriesQueries
                .itemFacts(source)
                .awaitAsList()
                .mapTo(mutableSetOf()) { it.request_id to it.path },
        )
    }

/** The places of [this] by the item that holds them: a place in an item is the item's, or a field of it. */
private fun <T> Map<Pair<Long, String>, T>.byItem(items: Map<Long, Set<String>>): Map<Pair<Long, String>, T> =
    entries
        .mapNotNull { [place, value] ->
            val [request, path] = place
            val paths = items[request] ?: return@mapNotNull null
            var holder = path
            while (holder !in paths) {
                val cut = holder.lastIndexOfAny(charArrayOf('.', '['))
                if (cut <= 0) return@mapNotNull null
                holder = holder.take(cut)
            }
            (request to holder) to value
        }.toMap()

/** Where [spot] is among all the items of the download [source], counted from 0, or null if it isn't one of them. */
internal suspend fun LedgerDatabase.itemIndex(
    source: Long,
    spot: SourceSpot,
): Int? {
    val items = downloadedItems(source)
    val index =
        when (spot) {
            is SourceSpot.Item -> {
                items.indexOfFirst { it.requestId == spot.request && it.path == spot.path }
            }

            is SourceSpot.Row -> {
                val request =
                    read.downloadsQueries
                        .requestIds(source)
                        .awaitAsList()
                        .getOrNull(spot.position.sheet.toInt())
                val first = items.indexOfFirst { it.requestId == request }
                val at = first + spot.position.row.toInt()
                if (first >= 0 && items.getOrNull(at)?.requestId == request) at else -1
            }
        }
    return index.takeIf { it >= 0 }
}

/**
 * The items of the download [source] that are [filter] and hold [words], in the order that they came, up to [limit] of
 * them.
 */
internal suspend fun LedgerDatabase.itemLines(
    source: Long,
    limit: Int,
    filter: RowFilter,
    words: String,
    skip: Int = 0,
): List<ItemLine> {
    val items = downloadedItems(source)
    if (items.isEmpty()) return emptyList()
    val places = items.groupBy({ it.requestId }, { it.path }).mapValues { it.value.toSet() }
    val outcomes = outcomes(source)
    val payments = outcomes.payments.byItem(places)
    val waiting = outcomes.waiting.byItem(places)
    val unread = outcomes.unread.byItem(places)
    val orders =
        outcomes.orders
            .associateWith { true }
            .byItem(places)
            .keys
    val facts =
        outcomes.facts
            .associateWith { true }
            .byItem(places)
            .keys

    fun line(
        number: Int,
        item: DownloadedItem,
    ): Pair<RowFilter, ItemLine> {
        val place = item.requestId to item.path
        val error = unread[place]
        val transaction = payments[place]
        val aside = waiting[place]
        val [what, became] =
            when {
                error != null -> RowFilter.UNREAD to "It couldn't be read: $error"
                transaction != null -> RowFilter.PAYMENT to "A payment"
                aside != null -> RowFilter.WAITING to "Not counted yet: $aside"
                place in orders -> RowFilter.NOTHING to "An order"
                place in facts -> RowFilter.NOTHING to "It only says something about an account"
                item.leftOut != null -> RowFilter.NOTHING to "Left out: ${item.leftOut}"
                else -> RowFilter.NOTHING to "Nothing was made of it"
            }
        return what to ItemLine(number, item.request, item.requestId, item.path, says(item.json), became, transaction, error != null)
    }
    val needle = words.trim()
    return items
        .asSequence()
        .mapIndexed { index, item -> (index + 1) to item }
        .filter { [_, item] -> needle.isEmpty() || item.json.toString().contains(needle, ignoreCase = true) }
        .map { [number, item] -> line(number, item) }
        .filter { [what, _] -> filter == RowFilter.ALL || what == filter }
        .map { it.second }
        .drop(skip)
        .take(limit)
        .toList()
}

/** How many of an item's fields its line says. */
private const val FIELDS = 8

/** The first fields of an item: those that are a value of their own. */
private fun says(item: JsonElement): String =
    when (item) {
        is JsonObject -> {
            item.entries
                .mapNotNull { [name, value] -> (value as? JsonPrimitive)?.let { "$name ${it.content}" } }
                .take(FIELDS)
                .joinToString("  ·  ")
        }

        is JsonArray -> {
            item.filterIsInstance<JsonPrimitive>().take(FIELDS).joinToString("  ·  ") { it.content }
        }

        is JsonPrimitive -> {
            item.content
        }
    }

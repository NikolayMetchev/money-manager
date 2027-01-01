package com.moneymanager.apiimporter

import com.moneymanager.csvimporter.ENCLOSING
import com.moneymanager.csvimporter.Item
import com.moneymanager.csvimporter.ItemRow
import com.moneymanager.csvimporter.Row
import com.moneymanager.csvimporter.Sample
import com.moneymanager.csvimporter.SampleSheet
import com.moneymanager.csvimporter.itemsOf
import com.moneymanager.csvimporter.steps
import com.moneymanager.csvimporter.walkJson
import com.moneymanager.domain.model.Place
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.rules.Request
import com.moneymanager.domain.model.rules.Strategy
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** How many fields of a request's items are listed, and how many entries of a list within one. */
private const val MAX_FIELDS = 80
private const val LIST_ENTRIES = 3

/**
 * Kept responses, to try a changed strategy on: those of a download, of a download's file, or of a try of the server. A sample
 * has one sheet for each request, whose rows are its items and whose columns are their fields' paths.
 */
class OpenedDownload(
    val exchanges: List<Exchange>,
    /** The responses of earlier downloads, for the requests that read all that they returned. */
    private val previous: List<Exchange> = emptyList(),
) {
    suspend fun sample(strategy: Strategy): Sample {
        currentCoroutineContext().ensureActive()
        val earlier = strategy.itemsByRequest(previous)
        val output = strategy.readDownload(exchanges, earlier, traced = true)
        val inputs = mutableMapOf<SourceRow, Row>()
        val itemPaths = mutableMapOf<SourceRow, Place.JsonPath>()
        val parsed = exchanges.map { runCatching { Json.parseToJsonElement(it.body) }.getOrNull() }
        val byRequest = strategy.requests.associateBy { it.name }
        val elements =
            exchanges.indices.associateWith { index ->
                val json = parsed[index] ?: return@associateWith emptyList()
                itemsOf(json, byRequest[exchanges[index].request]?.items, index)
            }
        val sheets =
            strategy.itemRows(exchanges, earlier).map { [request, rows] ->
                val found = LinkedHashMap<SourceRow, Item>()
                for (row in rows) {
                    for (at in row.rows) {
                        inputs[at] = row
                        val item = elements.getValue(at.sheet)[at.row]
                        found[at] = item
                        itemPaths[at] = Place.JsonPath(at.sheet, item.path)
                    }
                }
                val columns =
                    found.values
                        .flatMap { fields(it.element, "") }
                        .distinct()
                        .take(MAX_FIELDS)
                val cells =
                    found.mapValues { [_, item] ->
                        columns.map { column ->
                            walkJson(item.element, "$", steps(column))
                                .firstOrNull()
                                ?.element
                                ?.written()
                                .orEmpty()
                        }
                    }
                SampleSheet(request.name, columns, cells, names(request, found.values.toList(), rows))
            }
        return Sample(true, sheets, output, inputs, itemPaths)
    }

    /** What a `{` can name besides the fields: the item's key, when the server answered, and what it was asked about. */
    private fun names(
        request: Request,
        items: List<Item>,
        rows: List<ItemRow>,
    ): List<String> {
        val scopes =
            exchanges
                .filter { it.request == request.name }
                .flatMap { exchange ->
                    exchange.scopes.entries.flatMap { [name, scope] -> fields(scope, "").map { field -> "@$name.$field" } }
                }.distinct()
        val around =
            items
                .flatMap { it.enclosing }
                .flatMap { enclosing -> values(enclosing.element).map { field -> "$ENCLOSING$field" } }
                .distinct()
        return listOfNotNull(
            "@key".takeIf { items.any { item -> item.key != null } },
            "@responded".takeIf { rows.isNotEmpty() },
        ) + around + scopes
    }
}

/** The fields of [element] that are one value, which is what is read from around an item. */
private fun values(element: JsonElement): List<String> =
    (element as? JsonObject)
        ?.entries
        ?.filter { it.value is JsonPrimitive }
        ?.map { it.key }
        .orEmpty()

private fun fields(
    element: JsonElement,
    path: String,
): List<String> =
    when (element) {
        is JsonObject -> {
            element.entries.flatMap { [name, child] -> fields(child, if (path.isEmpty()) name else "$path.$name") }
        }

        is JsonArray -> {
            element.take(LIST_ENTRIES).flatMapIndexed { index, child -> fields(child, "$path[$index]") }
        }

        else -> {
            listOfNotNull(path.takeIf { it.isNotEmpty() })
        }
    }

private fun JsonElement.written(): String =
    when (this) {
        JsonNull -> ""
        is JsonPrimitive -> content
        else -> toString()
    }

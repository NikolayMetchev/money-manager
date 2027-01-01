package com.moneymanager.apiimporter

import com.moneymanager.csvimporter.Context
import com.moneymanager.csvimporter.Item
import com.moneymanager.csvimporter.ItemRow
import com.moneymanager.csvimporter.RowTrace
import com.moneymanager.csvimporter.StrategyOutput
import com.moneymanager.csvimporter.Trace
import com.moneymanager.csvimporter.itemsOf
import com.moneymanager.csvimporter.read
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.rules.Request
import com.moneymanager.domain.model.rules.Strategy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * What a strategy makes of a download: each request's items are rows for its own rules. An item's row is
 * `SourceRow(exchange, item)`, numbered as [exchanges] is, and its values are at `Place.JsonPath(exchange, path)` when its
 * response is kept. [earlier] is what earlier downloads returned, for `{@deposits[*].coin}`. `{@responded}` is when the
 * server answered, for what an item says of that moment: a balance.
 */
fun Strategy.readDownload(
    exchanges: List<Exchange>,
    earlier: Map<String, List<JsonElement>> = emptyMap(),
    traced: Boolean = false,
): StrategyOutput {
    val outputs =
        itemRows(exchanges, earlier).filter { it.first.rules.isNotEmpty() }.map { [request, rows] ->
            copy(rules = request.rules).read(rows, traced = traced).traceOf(request.name)
        }
    return StrategyOutput(
        outputs.flatMap { it.records },
        outputs.flatMap { it.entities },
        outputs.flatMap { it.orders },
        outputs.flatMap { it.unread },
        outputs.fold(emptyMap()) { all, output -> all + output.skipped },
        outputs.flatMap { it.problems },
        if (traced) outputs.mapNotNull { it.trace }.fold(Trace(), Trace::plus) else null,
    )
}

/** The rows that each request's rules see in [exchanges], in the order of the requests. */
internal fun Strategy.itemRows(
    exchanges: List<Exchange>,
    earlier: Map<String, List<JsonElement>>,
): List<Pair<Request, List<ItemRow>>> {
    val parsed = exchanges.map { runCatching { Json.parseToJsonElement(it.body) }.getOrNull() }
    val byRequest = requests.associateBy { it.name }
    val items =
        exchanges.mapIndexed { index, exchange ->
            val json = parsed[index] ?: return@mapIndexed emptyList()
            itemsOf(json, byRequest[exchange.request]?.items, index.takeIf { exchange.keep })
        }
    val lists =
        (earlier.keys + exchanges.map { it.request }).associateWith { name ->
            earlier[name].orEmpty().map { Item(it) } + exchanges.indices.filter { exchanges[it].request == name }.flatMap { items[it] }
        }
    return requests.map { request ->
        // An item that two windows or pages both return, under the same parents, is one item with two rows. Two alike in
        // one response are two. Where the request reads what is around an item, that is part of what the item is.
        val around = enclosingRead(request)
        val found =
            exchanges.indices.filter { exchanges[it].request == request.name }.flatMap { index ->
                val seen = mutableMapOf<Triple<JsonElement, String?, List<List<String>>>, Int>()
                items[index].mapIndexed { at, item ->
                    val read = ItemRow(item)
                    val itemKey = Triple(item.element, item.key, around.map { name -> read.read(name).map { it.value } })
                    val occurrence = (seen[itemKey] ?: 0) + 1
                    seen[itemKey] = occurrence
                    Found(index, item, SourceRow(index, at), Triple(itemKey, exchanges[index].scopes, occurrence))
                }
            }
        val rows =
            found.groupBy { it.key }.values.map { same ->
                val first = same.first()
                ItemRow(
                    first.item,
                    same.map { it.row }.toSet(),
                    exchanges[first.index].scopes.mapValues { Item(it.value) },
                    lists,
                    requestContext(request, exchanges[first.index]),
                )
            }
        request to rows
    }
}

/** The output with its row traces saying that they are of [request]'s rules. */
private fun StrategyOutput.traceOf(request: String): StrategyOutput =
    StrategyOutput(
        records,
        entities,
        orders,
        unread,
        skipped,
        problems,
        trace?.let { trace ->
            Trace(
                trace.rows.map { RowTrace(it.rows, request, it.applied, it.parts, it.alreadySaid, it.skippedBy, it.entities, it.sets) },
                trace.records,
            )
        },
    )

/** Each request's items in [exchanges], for the next download's `[*]` reads. */
fun Strategy.itemsByRequest(exchanges: List<Exchange>): Map<String, List<JsonElement>> {
    val byRequest = requests.associateBy { it.name }
    return exchanges
        .groupBy { it.request }
        .mapValues { [name, list] ->
            list
                .flatMap { exchange ->
                    runCatching { Json.parseToJsonElement(exchange.body) }
                        .getOrNull()
                        ?.let { itemsOf(it, byRequest[name]?.items, null) }
                        .orEmpty()
                }.map { it.element }
        }
}

/** An item of one response, and what makes it the same item as one another response returned. */
private class Found(
    val index: Int,
    val item: Item,
    val row: SourceRow,
    val key: Triple<Triple<JsonElement, String?, List<List<String>>>, Map<String, JsonElement>, Int>,
)

/** The names [request] reads from the objects around its items. */
private fun enclosingRead(request: Request): List<String> =
    ENCLOSING_NAME
        .findAll(Json.encodeToString(Request.serializer(), request))
        .map { it.groupValues[1] }
        .distinct()
        .toList()

private val ENCLOSING_NAME = Regex("""\{(@up\.[^{}]+)\}""")

/** When the server answered the request an item came in. */
const val RESPONDED = "@responded"

/** The request bounds are evidence for records whose precise event time the server did not supply. */
private fun requestContext(
    request: Request,
    exchange: Exchange,
): Context {
    val facts = mutableMapOf(RESPONDED to Fact(exchange.respondedAt.toString()))
    request.window?.let { window ->
        val query = requestedQuery(exchange.url)
        (query[window.from] ?: query["ws"])?.let { facts["@windowFrom"] = Fact(it) }
        (query[window.to] ?: query["we"])?.let { facts["@windowTo"] = Fact(it) }
    }
    return Context(facts)
}

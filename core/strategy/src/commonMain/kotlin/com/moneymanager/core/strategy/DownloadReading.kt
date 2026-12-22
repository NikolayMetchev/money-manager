package com.moneymanager.core.strategy

import com.moneymanager.core.model.SourceRow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * What a strategy makes of a download: each request's items are rows for its own rules. An item's row is
 * `SourceRow(exchange, item)`, numbered as [exchanges] is, and its values are at `Place.JsonPath(exchange, path)` when its
 * response is kept. [earlier] is what earlier downloads returned, for `{@deposits[*].coin}`.
 */
fun Strategy.readDownload(
    exchanges: List<Exchange>,
    earlier: Map<String, List<JsonElement>> = emptyMap(),
): StrategyOutput {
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
    val outputs =
        requests.filter { it.rules.isNotEmpty() }.map { request ->
            val rows =
                exchanges.indices.filter { exchanges[it].request == request.name }.flatMap { index ->
                    items[index].mapIndexed { at, item ->
                        ItemRow(item, setOf(SourceRow(index, at)), exchanges[index].scopes.mapValues { Item(it.value) }, lists)
                    }
                }
            copy(rules = request.rules).read(rows)
        }
    return StrategyOutput(
        outputs.flatMap { it.records },
        outputs.flatMap { it.entities },
        outputs.flatMap { it.orders },
        outputs.flatMap { it.unread },
        outputs.fold(emptyMap()) { all, output -> all + output.skipped },
        outputs.flatMap { it.problems },
    )
}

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

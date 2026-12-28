package com.moneymanager.apiimporter

import com.moneymanager.csvimporter.Compiled
import com.moneymanager.csvimporter.Evaluation
import com.moneymanager.csvimporter.Item
import com.moneymanager.csvimporter.ItemRow
import com.moneymanager.csvimporter.Segment
import com.moneymanager.csvimporter.itemsOf
import com.moneymanager.csvimporter.segments
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.domain.model.rules.Value
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlin.time.Instant

/** Reconstruct the request names and scopes of responses kept by an earlier importer, without calling the provider. */
fun Strategy.replay(
    answers: List<Pair<String, String>>,
    time: Instant,
    earlier: Map<String, List<JsonElement>> = emptyMap(),
): Download {
    val base = requireNotNull(api).url.trimEnd('/')
    val exchanges = mutableListOf<Exchange>()
    val found = mutableMapOf<String, MutableList<Pair<Item, Map<String, JsonElement>>>>()
    val compiled = Compiled()
    val pending = answers.toMutableList()
    for (request in requests) {
        val parents =
            request.forEach?.let { name ->
                val previous = earlier[name].orEmpty().map { Item(it) to emptyMap<String, JsonElement>() }
                (previous + found[name].orEmpty()).distinctBy { it.first.element }.map { [item, scopes] ->
                    scopes + (name to item.element)
                }
            } ?: listOf(emptyMap())
        for (scopes in parents.asReversed()) {
            val lists =
                (earlier.keys + found.keys).associateWith { name ->
                    earlier[name].orEmpty().map { Item(it) } + found[name].orEmpty().map { it.first }
                }
            val row = ItemRow(Item(JsonNull), scopes = scopes.mapValues { Item(it.value) }, lists = lists)
            val evaluation = Evaluation(row, emptyMap(), compiled)
            val paths = (listOf(request.path) + request.earlierPaths).mapNotNull { evaluation.text(Value.Text(it))?.value }
            if (paths.isEmpty()) continue
            val query = request.query.filterKeys { it != request.paging?.send }.mapValues { [_, value] -> evaluation.text(value)?.value }
            val fanOutColumn = segments(request.path).filterIsInstance<Segment.Column>().singleOrNull()
            val fanOutValue = fanOutColumn?.let { evaluation.text(Value.Text("{${it.name}}"))?.value }
            val legacyPath = fanOutColumn?.let { request.path.replace("{${it.name}}", "{fanOut}") }
            val matching =
                pending.filter { [url, _] ->
                    val actualPath = url.substringBefore('?').removePrefix(base)
                    val recorded = requestedQuery(url)
                    val pathMatches =
                        actualPath in paths ||
                            (fanOutValue != null && actualPath == legacyPath && recorded["fv"] == fanOutValue)
                    pathMatches &&
                        query.all { [name, value] ->
                            val scoped = (request.query[name] as? Value.Text)?.template?.startsWith("{@") == true
                            value != null && (recorded[name] == value || (scoped && recorded["fv"] == value))
                        }
                }
            pending.removeAll(matching.toSet())
            for ([url, body] in matching) {
                val json = runCatching { Json.parseToJsonElement(body) }.getOrNull() ?: continue
                val whole = Evaluation(ItemRow(Item(json), scopes = scopes.mapValues { Item(it.value) }), emptyMap(), compiled)
                if (request.ok.all { whole.holds(it) }) {
                    exchanges += Exchange(request.name, request.method, url, emptyMap(), time, body, time, scopes, request.keep)
                    found.getOrPut(request.name) { mutableListOf() } += itemsOf(json, request.items, null).map { it to scopes }
                }
            }
        }
    }
    // The caller can see when a recorded request did not have a corresponding strategy request.
    return Download(exchanges, emptyMap(), pending.map { "No matching request: ${it.first.substringBefore('?')}" })
}

internal fun requestedQuery(url: String): Map<String, String> {
    val query = parseQuery(url.substringAfter('?', ""))
    val endpoint = query["ep"] ?: return query
    return query + parseQuery(endpoint.substringAfter('?', ""))
}

private fun parseQuery(query: String): Map<String, String> =
    query.split('&').filter { it.isNotEmpty() }.associate {
        percentDecode(it.substringBefore('=')) to percentDecode(it.substringAfter('=', ""))
    }

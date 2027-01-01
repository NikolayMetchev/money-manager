package com.moneymanager.csvimporter

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.Place
import com.moneymanager.domain.model.SourceRow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * What the rules read: a row of a table, a row the text rules made, or an item of an API's response. They can't tell which.
 * Names that start with `@` aren't columns but what the reader knows: `{@file}`, `{@accounts.id}`.
 */
interface Row {
    /** Where its lines come from. */
    val rows: Set<SourceRow>

    /** What [name] holds: nothing if it is blank or the row doesn't have it, several for a path with `[*]`. */
    fun read(name: String): List<Fact<String>>
}

/** What a reader adds to every row: the file's name, the item a request was asked for. */
class Context(
    val values: Map<String, Fact<String>> = emptyMap(),
) {
    operator fun plus(other: Map<String, Fact<String>>): Context = Context(values + other)
}

/** A row of a table: a CSV, a sheet of a spreadsheet, a query's result. */
class TableRow(
    private val columns: List<String>,
    private val values: List<String>,
    private val row: SourceRow,
    private val context: Context = Context(),
) : Row {
    override val rows = setOf(row)

    override fun read(name: String): List<Fact<String>> {
        context.values[name]?.let { return listOfNotNull(it.takeIf { fact -> fact.value.isNotBlank() }) }
        val column = columns.indexOf(name)
        val value = values.getOrNull(column)?.takeIf { it.isNotBlank() } ?: return emptyList()
        return listOf(Fact(value, listOf(Place.Cell(row.sheet, row.row, column))))
    }
}

/** A row the text rules put together. Each value remembers the line it was captured from. */
class MadeRow(
    private val values: Map<String, Fact<String>>,
    override val rows: Set<SourceRow>,
    private val context: Context = Context(),
) : Row {
    override fun read(name: String): List<Fact<String>> =
        listOfNotNull((context.values[name] ?: values[name])?.takeIf { it.value.isNotBlank() })
}

/**
 * A value within a response, where it is, and its key in an object read with `[*]`. Without a [response] it has no place.
 * [enclosing] are the objects it was found inside, the nearest first.
 */
class Item(
    val element: JsonElement,
    val path: String = "$",
    val response: Int? = null,
    val key: String? = null,
    val enclosing: List<Item> = emptyList(),
)

/**
 * An item of an API's response. A column is a path: `{merchant.name}`, `{owners[0].name}`, and `{labels[*]}` for all of a
 * list. `{@accounts.id}` reads the item of `accounts` it was asked about, `{@deposits[*].coin}` every item `deposits` returned,
 * `{@key}` the item's key, and `{@up.updateTime}` the field of the nearest object around the item that has it.
 */
class ItemRow(
    private val item: Item,
    override val rows: Set<SourceRow> = emptySet(),
    private val scopes: Map<String, Item> = emptyMap(),
    private val lists: Map<String, List<Item>> = emptyMap(),
    private val context: Context = Context(),
) : Row {
    override fun read(name: String): List<Fact<String>> {
        context.values[name]?.let { return listOfNotNull(it.takeIf { fact -> fact.value.isNotBlank() }) }
        if (!name.startsWith("@")) return facts(item, steps(name))
        ofItem(name)?.let { return it }
        matchedList(name)?.let { return it }
        listName(name)?.let { list ->
            val rest = steps(name.substringAfter("[*]").removePrefix("."))
            return lists[list].orEmpty().flatMap { facts(it, rest) }
        }
        val scope = name.substring(1).substringBefore('.').substringBefore('[')
        return scopes[scope]?.let { facts(it, steps(name.substring(1 + scope.length).removePrefix("."))) }.orEmpty()
    }

    /** What is known of the item itself rather than written in it: its key, and what is around it. */
    private fun ofItem(name: String): List<Fact<String>>? =
        when {
            name == "@key" -> {
                listOfNotNull(item.key?.takeIf { it.isNotBlank() }?.let { Fact(it) })
            }

            name.startsWith(ENCLOSING) -> {
                val wanted = steps(name.removePrefix(ENCLOSING))
                item.enclosing.firstNotNullOfOrNull { around -> facts(around, wanted).takeIf { it.isNotEmpty() } }.orEmpty()
            }

            else -> {
                null
            }
        }

    /** Read a field of earlier items that satisfy every key comparison with this item. */
    private fun matchedList(name: String): List<Fact<String>>? {
        val match = MATCHED_LIST.matchEntire(name) ?: return null
        val [list, comparisons, read] = match.destructured
        val keys =
            comparisons.split(',').map { comparison ->
                val [earlier, current] = comparison.split('=', limit = 2)
                val field = steps(earlier.substringBefore('~'))
                val tolerance = earlier.substringAfter('~', "").takeIf { it.isNotEmpty() }?.let(::BigDecimal)
                ListKey(field, facts(item, steps(current)).map { it.value }.toSet(), tolerance)
            }
        return lists[list]
            .orEmpty()
            .filter { candidate -> keys.all { key -> facts(candidate, key.field).any { key.matches(it.value) } } }
            .flatMap { facts(it, steps(read)) }
            .distinctBy { it.value }
    }

    private class ListKey(
        val field: List<Step>,
        val values: Set<String>,
        val tolerance: BigDecimal?,
    ) {
        fun matches(value: String): Boolean {
            if (tolerance == null) return value in values
            val amount = parseAmount(value) ?: return false
            return values.any { text -> parseAmount(text)?.let { (amount - it).abs() <= tolerance } == true }
        }
    }

    private fun facts(
        item: Item,
        steps: List<Step>,
    ): List<Fact<String>> =
        walkJson(item.element, item.path, steps).mapNotNull { found ->
            found.element.text()?.let { Fact(it, listOfNotNull(item.response?.let { response -> Place.JsonPath(response, found.path) })) }
        }

    private fun JsonElement.text(): String? =
        when (this) {
            JsonNull -> null
            is JsonPrimitive -> content.takeIf { it.isNotBlank() }
            else -> null
        }
}

/** What the path finds within [element], at [at]: an object read with `[*]` gives each value's key. */
fun walkJson(
    element: JsonElement,
    at: String,
    steps: List<Step>,
    key: String? = null,
    enclosing: List<Item> = emptyList(),
): List<Item> {
    val step = steps.firstOrNull() ?: return listOf(Item(element, at, key = key, enclosing = enclosing))
    val rest = steps.drop(1)
    val around = if (element is JsonObject) listOf(Item(element, at)) + enclosing else enclosing
    return when (step) {
        is Step.Field -> {
            (element as? JsonObject)?.get(step.name)?.let { walkJson(it, "$at.${step.name}", rest, key, around) }.orEmpty()
        }

        is Step.Index -> {
            (element as? JsonArray)?.getOrNull(step.index)?.let { walkJson(it, "$at[${step.index}]", rest, key, around) }.orEmpty()
        }

        Step.All -> {
            when (element) {
                is JsonArray -> element.flatMapIndexed { index, child -> walkJson(child, "$at[$index]", rest, key, around) }
                is JsonObject -> element.entries.flatMap { [name, child] -> walkJson(child, "$at.$name", rest, name, around) }
                else -> emptyList()
            }
        }
    }
}

/** The items of [response] at [path], which may be an array (each element) or an object read with `[*]`; all of it without one. */
fun itemsOf(
    response: JsonElement,
    path: String?,
    index: Int?,
): List<Item> {
    if (path.isNullOrBlank()) return listOf(Item(response, response = index))
    return walkJson(response, "$", steps(path)).flatMap { found ->
        val element = found.element
        val enclosing = found.enclosing.map { Item(it.element, it.path, index) }
        if (element is JsonArray && !path.endsWith("[*]")) {
            element.mapIndexed { i, child -> Item(child, "${found.path}[$i]", index, found.key, enclosing) }
        } else {
            listOf(Item(element, found.path, index, found.key, enclosing))
        }
    }
}

sealed interface Step {
    data class Field(
        val name: String,
    ) : Step

    data class Index(
        val index: Int,
    ) : Step

    data object All : Step
}

/** `owners[0].name` as its steps. */
fun steps(path: String): List<Step> =
    path.split('.').flatMap { part ->
        val name = part.substringBefore('[')
        val indexes =
            BRACKETS.findAll(part).map { match ->
                val inside = match.groupValues[1]
                if (inside == "*") Step.All else Step.Index(inside.toInt())
            }
        listOfNotNull(name.takeIf { it.isNotEmpty() }?.let { Step.Field(it) }) + indexes
    }

/** What starts a name that reads a field of an object around the item. */
const val ENCLOSING = "@up."

private const val LIST_COMPARISON = """[^=,~\]]+(?:~\d+(?:\.\d+)?)?=[^=,\]]+"""
internal val MATCHED_LIST = Regex("""@([^\[]+)\[($LIST_COMPARISON(?:,$LIST_COMPARISON)*)\]\.(.+)""")

private val BRACKETS = Regex("""\[(\*|\d+)\]""")

/** Whether [name] is a path through an item rather than a column's name. */
internal fun isPath(name: String): Boolean = '.' in name || BRACKETS.containsMatchIn(name)

/** Puts [value] under [key] unless something is there already: the first to say something wins. */
internal fun <K, V> MutableMap<K, V>.keepFirst(
    key: K,
    value: V,
) {
    if (key !in this) this[key] = value
}

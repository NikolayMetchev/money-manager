package com.moneymanager.core.strategy

import com.moneymanager.core.model.Fact
import com.moneymanager.core.model.Place
import com.moneymanager.core.model.SourceRow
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
    operator fun plus(other: Map<String, Fact<String>>) = Context(values + other)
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
 * An item of an API's response, at [path] within [response]. A column is a path: `{merchant.name}`, `{owners[0].name}`, and
 * `{labels[*]}` for all of a list.
 */
@Suppress("unused") // The API reader uses this row in S5.
class ItemRow(
    private val item: JsonElement,
    private val response: Int,
    private val path: String,
    private val context: Context = Context(),
) : Row {
    override val rows: Set<SourceRow> = emptySet()

    override fun read(name: String): List<Fact<String>> {
        context.values[name]?.let { return listOfNotNull(it.takeIf { fact -> fact.value.isNotBlank() }) }
        if (name.startsWith("@")) return emptyList()
        return walk(item, path, steps(name)).mapNotNull { [element, at] ->
            element.text()?.let { Fact(it, listOf(Place.JsonPath(response, at))) }
        }
    }

    private fun walk(
        element: JsonElement,
        at: String,
        steps: List<Step>,
    ): List<Pair<JsonElement, String>> {
        val step = steps.firstOrNull() ?: return listOf(element to at)
        val rest = steps.drop(1)
        return when (step) {
            is Step.Field -> {
                (element as? JsonObject)?.get(step.name)?.let { walk(it, "$at.${step.name}", rest) }.orEmpty()
            }

            is Step.Index -> {
                (element as? JsonArray)?.getOrNull(step.index)?.let { walk(it, "$at[${step.index}]", rest) }.orEmpty()
            }

            Step.All -> {
                when (element) {
                    is JsonArray -> element.flatMapIndexed { index, child -> walk(child, "$at[$index]", rest) }
                    is JsonObject -> element.entries.flatMap { [key, child] -> walk(child, "$at.$key", rest) }
                    else -> emptyList()
                }
            }
        }
    }

    private fun JsonElement.text(): String? =
        when (this) {
            JsonNull -> null
            is JsonPrimitive -> content.takeIf { it.isNotBlank() }
            else -> null
        }
}

private sealed interface Step {
    data class Field(
        val name: String,
    ) : Step

    data class Index(
        val index: Int,
    ) : Step

    data object All : Step
}

/** `owners[0].name` as its steps. */
private fun steps(path: String): List<Step> =
    path.split('.').flatMap { part ->
        val name = part.substringBefore('[')
        val indexes =
            BRACKETS.findAll(part).map { match ->
                val inside = match.groupValues[1]
                if (inside == "*") Step.All else Step.Index(inside.toInt())
            }
        listOfNotNull(name.takeIf { it.isNotEmpty() }?.let { Step.Field(it) }) + indexes
    }

private val BRACKETS = Regex("""\[(\*|\d+)]""")

/** Whether [name] is a path through an item rather than a column's name. */
internal fun isPath(name: String): Boolean = '.' in name || BRACKETS.containsMatchIn(name)

/** Puts [value] under [key] unless something is there already: the first to say something wins. */
internal fun <K, V> MutableMap<K, V>.keepFirst(
    key: K,
    value: V,
) {
    if (key !in this) this[key] = value
}

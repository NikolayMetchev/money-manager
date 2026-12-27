package com.moneymanager.strategycatalog

import com.moneymanager.csvimporter.StrategyJson
import com.moneymanager.domain.model.rules.Strategy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** One part in which two files differ, with what each has there. An empty value is a part that one hasn't got. */
data class DifferingPart(
    val path: String,
    val here: String,
    val there: String,
)

/** The paths at which two strategies differ, read from their canonical JSON. A rule's position is part of its path. */
fun differences(
    old: Strategy,
    new: Strategy,
): List<String> = differingParts(old, new).map { it.path }

fun differingParts(
    old: Strategy,
    new: Strategy,
): List<DifferingPart> = differingParts(StrategyJson.write(old), StrategyJson.write(new), "the strategy")

/** As [differingParts] of two strategies, for any two files of JSON. [whole] names a difference of the file itself. */
fun differingParts(
    old: String,
    new: String,
    whole: String = "the file",
): List<DifferingPart> {
    val found = mutableListOf<DifferingPart>()
    compare("", Json.parseToJsonElement(old), Json.parseToJsonElement(new), found, whole)
    return found
}

private fun compare(
    path: String,
    old: JsonElement?,
    new: JsonElement?,
    found: MutableList<DifferingPart>,
    whole: String,
) {
    if (old == new) return
    when (old) {
        is JsonObject -> {
            if (new is JsonObject) {
                for (key in (old.keys + new.keys).distinct()) {
                    compare(if (path.isEmpty()) key else "$path.$key", old[key], new[key], found, whole)
                }
                return
            }
        }

        is JsonArray -> {
            if (new is JsonArray && old.size == new.size) {
                for (index in old.indices) compare("$path[$index]", old[index], new[index], found, whole)
                return
            }
        }

        else -> {}
    }
    found += DifferingPart(path.ifEmpty { whole }, shown(old), shown(new))
}

private fun shown(element: JsonElement?): String =
    when (element) {
        null -> ""
        is JsonPrimitive -> element.content
        else -> element.toString()
    }

package com.moneymanager.core.strategy

import kotlinx.serialization.json.Json

/** A strategy that can't be used, and everything that is wrong with it. */
class StrategyException(
    val problems: List<String>,
    cause: Throwable? = null,
) : IllegalArgumentException(problems.joinToString("\n"), cause)

/** Reads and writes strategies. An unknown field is never ignored, as it would be a rule that silently does nothing. */
object StrategyJson {
    private val json =
        Json {
            ignoreUnknownKeys = false
            explicitNulls = false
            prettyPrint = true
            prettyPrintIndent = "  "
        }

    /** The strategy that [text] says, checked. Throws [StrategyException] with every problem found. */
    fun read(text: String): Strategy {
        val strategy =
            try {
                json.decodeFromString<Strategy>(text)
            } catch (e: IllegalArgumentException) {
                // A SerializationException is one too.
                throw StrategyException(listOf(e.readable()), e)
            }
        val problems = strategy.problems()
        if (problems.isNotEmpty()) throw StrategyException(problems)
        return strategy
    }

    fun write(strategy: Strategy): String = json.encodeToString(strategy)

    /** kotlinx's first line says what and where; the rest suggests settings that a strategy must never have. */
    private fun Exception.readable(): String {
        val first = message.orEmpty().lineSequence().first()
        val unknown = UNKNOWN_KEY.find(first)
        return when {
            unknown != null -> {
                val where =
                    unknown.groupValues[2]
                        .removePrefix("$")
                        .removePrefix(".")
                        .ifEmpty { "The strategy" }
                """$where: there is no field called "${unknown.groupValues[1]}""""
            }

            else -> {
                first.removePrefix("Unexpected JSON token at offset ").ifEmpty { "Not a strategy" }
            }
        }
    }

    private val UNKNOWN_KEY = Regex("""unknown key '([^']*)'(?: at (?:offset \d+ at )?path: (\S*))?""", RegexOption.IGNORE_CASE)
}

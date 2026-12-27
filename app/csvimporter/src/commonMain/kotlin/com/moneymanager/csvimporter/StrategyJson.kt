package com.moneymanager.csvimporter

import com.moneymanager.domain.model.rules.Strategy
import kotlinx.serialization.json.Json

/** A strategy that can't be used, and everything that is wrong with it. */
class StrategyException(
    /** Each problem with where it is, for an editor to mark. */
    val found: List<Problem>,
    cause: Throwable? = null,
) : IllegalArgumentException(found.joinToString("\n"), cause) {
    /** The same as sentences. */
    val problems: List<String> get() = found.map { it.toString() }
}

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
        val strategy = parse(text)
        val problems = strategy.problems()
        if (problems.isNotEmpty()) throw StrategyException(problems)
        return strategy
    }

    /** The strategy that [text] says, not yet checked, as an editor holds one that is half typed. */
    fun parse(text: String): Strategy =
        try {
            json.decodeFromString<Strategy>(text)
        } catch (e: IllegalArgumentException) {
            // A SerializationException is one too.
            throw StrategyException(listOf(e.problem(text)), e)
        }

    fun write(strategy: Strategy): String = json.encodeToString(strategy)

    /**
     * kotlinx's first line says what and where; the rest suggests settings that a strategy must never have. A broken text
     * also has the place in [text] where it broke.
     */
    private fun Exception.problem(text: String): Problem {
        val first = message.orEmpty().lineSequence().first()
        val unknown = UNKNOWN_KEY.find(first)
        if (unknown != null) {
            val path = unknown.groupValues[2].fromRoot()
            val field = "there is no field called \"${unknown.groupValues[1]}\""
            return Problem(path, if (path.isEmpty()) "The strategy: $field" else field)
        }
        val line =
            OFFSET
                .find(first)
                ?.groupValues
                ?.get(1)
                ?.toIntOrNull()
                ?.let { at -> text.take(at).count { it == '\n' } + 1 }
        return Problem("", first.removePrefix("Unexpected JSON token at offset ").ifEmpty { "Not a strategy" }, line = line)
    }

    private fun String.fromRoot() = removePrefix("$").removePrefix(".")

    private val UNKNOWN_KEY = Regex("""unknown key '([^']*)'(?: at (?:offset \d+ at )?path: (\S*))?""", RegexOption.IGNORE_CASE)
    private val OFFSET = Regex("""at offset (\d+)""")
}

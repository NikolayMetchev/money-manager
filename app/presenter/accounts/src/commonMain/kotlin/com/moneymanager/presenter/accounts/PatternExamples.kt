package com.moneymanager.presenter.accounts

import com.moneymanager.regex.compileRegex
import com.moneymanager.regex.firstMatch

/** What a pattern does, of the names that have been met. */
data class PatternExamples(
    /** Why it can't be used. */
    val problem: String? = null,
    /** Names that it fits, and whose they are now. */
    val lines: List<String> = emptyList(),
    /** Further names that it fits. */
    val more: Int = 0,
)

private const val MOST_EXAMPLES = 6

/**
 * The [names] that [pattern] fits, each with its account. A pattern for a name has to fit all of it, and one for money that
 * goes through an account takes who is named from its first group.
 */
internal fun patternExamples(
    pattern: String,
    names: List<Pair<String, String>>,
    through: Boolean,
): PatternExamples {
    val trimmed = pattern.trim()
    if (trimmed.isEmpty()) return PatternExamples()
    val regex =
        try {
            compileRegex(trimmed)
        } catch (refused: IllegalArgumentException) {
            return PatternExamples(problem = "This isn't a pattern: ${refused.message.orEmpty().lineSequence().first()}")
        }
    val fitted =
        names.mapNotNull { [name, account] ->
            val match = regex.firstMatch(name)?.takeIf { it.value == name } ?: return@mapNotNull null
            if (through) {
                val to = match.groupValues.getOrNull(1)?.takeIf { it.isNotBlank() }
                "$name: to ${to ?: "nobody named"}"
            } else {
                "$name: now $account"
            }
        }
    return PatternExamples(lines = fitted.take(MOST_EXAMPLES), more = maxOf(fitted.size - MOST_EXAMPLES, 0))
}

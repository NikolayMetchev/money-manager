package com.moneymanager.core.strategy

/** Something wrong in a strategy, and where, so that an editor can mark the field. */
data class Problem(
    /** As a strategy's JSON writes it: `rules[0].then.lines.own.amount`. Empty when it is the whole strategy. */
    val path: String,
    val message: String,
    /** The name of the rule it is in, if it has one. */
    val rule: String? = null,
    /** The line of the text it was read from, counted from 1, for text that isn't a strategy. */
    val line: Int? = null,
) {
    /** The sentence a person is told, which starts with where it is. */
    override fun toString(): String =
        when {
            path.isEmpty() || path == NAME_PATH -> message
            rule == null -> "$path: $message"
            else -> RULE.replaceFirst(path, "$0 (\"${Regex.escapeReplacement(rule)}\")") + ": $message"
        }
}

/** A problem with the name itself is said without its path. */
internal const val NAME_PATH = "name"

private val RULE = Regex("""(?:^|\.)(?:rules|text)\[\d+\]""")

package com.moneymanager.regex

import com.moneymanager.regex.engine.EngineRegex
import com.moneymanager.regex.engine.MatchResultImpl

actual class PortableRegex actual constructor(
    pattern: String,
    options: Set<RegexOption>,
) {
    internal val regex = EngineRegex(pattern, options)

    actual val pattern: String get() = regex.pattern

    actual fun containsMatchIn(input: CharSequence): Boolean = regex.containsMatchIn(input)

    actual infix fun matches(input: CharSequence): Boolean = regex.matches(input)

    actual fun replaceFirst(
        input: CharSequence,
        replacement: String,
    ): String = regex.replaceFirst(input, replacement)

    override fun toString(): String = regex.toString()
}

actual fun PortableRegex.firstMatch(input: CharSequence): MatchResult? = regex.find(input)

actual fun MatchResult.groupRange(name: String): IntRange? {
    // Kotlin/JS's MatchGroup has no range, but the engine that made the match knows where its groups are.
    val result = this as MatchResultImpl
    val index = requireNotNull(result.regex.nativePattern.groupNameToIndex[name]) { "There is no group called $name" }
    return if (result.getStart(index) < 0) null else result.getStart(index) until result.getEnd(index)
}

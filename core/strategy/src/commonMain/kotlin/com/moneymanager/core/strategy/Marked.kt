package com.moneymanager.core.strategy

/** A part of a line that a person marked, and what it is to be called. */
data class Marked(
    val name: String,
    val span: IntRange,
)

/**
 * The pattern that captures the [marked] parts of [line], each by its name, and fits the lines that are alike: words stay
 * as they are, numbers can be any digits, and space can be any width. A marked part can't overlap another.
 */
fun patternFrom(
    line: String,
    marked: List<Marked>,
): String {
    val parts = marked.sortedBy { it.span.first }
    require(parts.all { !it.span.isEmpty() && it.span.first >= 0 && it.span.last < line.length }) { "A part is outside the line" }
    require(parts.zipWithNext().all { [first, second] -> first.span.last < second.span.first }) { "Two parts overlap" }
    require(parts.all { GROUP.matches(it.name) }) { "A part's name is letters and digits, starting with a letter" }
    require(parts.map { it.name }.toSet().size == parts.size) { "Two parts have the same name" }
    val pattern = StringBuilder("^")
    var at = 0
    for (part in parts) {
        pattern.append(literal(line.substring(at, part.span.first)))
        val value = line.substring(part.span)
        pattern.append("(?<${part.name}>").append(shape(value, part.span.last == line.lastIndex)).append(')')
        at = part.span.last + 1
    }
    pattern.append(literal(line.substring(at))).append('$')
    return pattern.toString()
}

/** Text between the marked parts. */
private fun literal(text: String): String =
    TOKEN.findAll(text).joinToString("") { match ->
        val token = match.value
        when {
            token.first().isWhitespace() -> " +"
            token.first().isDigit() -> "\\d+"
            else -> token.map { if (it in SPECIAL) "\\$it" else "$it" }.joinToString("")
        }
    }

/** What fits a marked part and others of its kind: an amount, a date written like it, or any text. */
private fun shape(
    value: String,
    last: Boolean,
): String =
    when {
        AMOUNT_LIKE.matches(value) -> {
            """[-+(]?[£$€]?[\d,]*\d(?:\.\d+)?\)?"""
        }

        DATE_LIKE.matches(value) -> {
            TOKEN.findAll(value).joinToString("") { match ->
                val token = match.value
                when {
                    token.first().isDigit() -> "\\d{1,${maxOf(token.length, 2)}}"
                    token.first().isLetter() -> "[A-Za-z]{${token.length}}"
                    else -> literal(token)
                }
            }
        }

        // Text up to the end of the line takes all of it.
        last -> {
            ".+"
        }

        else -> {
            ".+?"
        }
    }

private val GROUP = Regex("[a-zA-Z][a-zA-Z0-9]*")
private val TOKEN = Regex("""\s+|\d+|[A-Za-z]+|[^\sA-Za-z0-9]""")
private val AMOUNT_LIKE = Regex("""[-+(]?[£$€]?(?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d+)?\)?""")

private const val MONTH =
    """(?:[Jj]an|[Ff]eb|[Mm]ar|[Aa]pr|[Mm]ay|[Jj]un|[Jj]ul|[Aa]ug|[Ss]ep|[Oo]ct|[Nn]ov|[Dd]ec|""" +
        """JAN|FEB|MAR|APR|MAY|JUN|JUL|AUG|SEP|OCT|NOV|DEC)[A-Za-z]*"""
private val DATE_LIKE = Regex("""\d{1,4}[-/. ](?:\d{1,2}|$MONTH)(?:[-/. ]\d{2,4})?""")
private const val SPECIAL = """\^$.|?*+()[]{}"""

/**
 * A pattern that fits [text] wherever it stands, and others like it: words stay as they are, numbers can be any digits,
 * and space can be any width.
 */
fun patternOf(text: String): String = literal(text)

package com.moneymanager.core.strategy

/** Android exposes only unary custom SQLite functions. Preserve the two SQL expressions as text joined by a slash. */
internal fun androidRatio(sql: String): String = RatioCalls(sql).rewrite()

private class RatioCalls(
    private val sql: String,
) {
    private var at = 0

    fun rewrite(): String =
        buildString {
            while (at < sql.length) {
                val start = at
                skipQuotedOrComment()
                if (at != start) {
                    append(sql.substring(start, at))
                } else if (sql[at].isLetter() || sql[at] == '_') {
                    while (at < sql.length && (sql[at].isLetterOrDigit() || sql[at] == '_')) at++
                    val name = sql.substring(start, at)
                    append(name)
                    if (name.equals("decimal_ratio", ignoreCase = true)) {
                        while (at < sql.length && sql[at].isWhitespace()) append(sql[at++])
                        if (at < sql.length && sql[at] == '(') append(arguments())
                    }
                } else {
                    append(sql[at++])
                }
            }
        }

    private fun arguments(): String {
        val start = ++at
        var comma = -1
        var depth = 0
        while (at < sql.length) {
            val before = at
            skipQuotedOrComment()
            if (at != before) continue
            when (sql[at]) {
                '(' -> {
                    depth++
                }

                ')' -> {
                    if (depth == 0) {
                        require(comma >= 0) { "decimal_ratio takes a numerator and a denominator" }
                        val numerator = androidRatio(sql.substring(start, comma))
                        val denominator = androidRatio(sql.substring(comma + 1, at++))
                        return "(($numerator) || '/' || ($denominator))"
                    } else {
                        depth--
                    }
                }

                ',' -> {
                    if (depth == 0) {
                        require(comma < 0) { "decimal_ratio takes a numerator and a denominator" }
                        comma = at
                    }
                }
            }
            at++
        }
        throw IllegalArgumentException("Unclosed decimal_ratio call")
    }

    private fun skipQuotedOrComment() {
        val char = sql[at]
        at =
            when {
                sql.startsWith("--", at) -> sql.indexOf('\n', at).let { if (it < 0) sql.length else it + 1 }
                sql.startsWith("/*", at) -> sql.indexOf("*/", at + 2).let { if (it < 0) sql.length else it + 2 }
                char in "'\"`[" -> sql.indexOf(if (char == '[') ']' else char, at + 1).let { if (it < 0) sql.length else it + 1 }
                else -> at
            }
    }
}

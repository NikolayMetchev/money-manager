package com.moneymanager.core.strategy

import com.moneymanager.core.model.EventTime
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TransitionHandler
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.toInstant
import kotlin.time.Instant

/**
 * One of a time value's formats: `iso`, `seconds`, `milliseconds`, or a pattern of the letters `y M d H h m s S a E X Z`, as
 * in `dd/MM/yyyy HH:mm`. A pattern reads month names in English. Anything else in it, or in quotes, must be there as written.
 */
internal sealed interface TimeFormat {
    /** What [text] says, in [zone] if it doesn't say its offset. A date without a year needs [yearFrom]. */
    fun parse(
        text: String,
        zone: TimeZone,
        yearFrom: LocalDate?,
    ): EventTime?

    data object Iso : TimeFormat {
        override fun parse(
            text: String,
            zone: TimeZone,
            yearFrom: LocalDate?,
        ): EventTime? {
            val trimmed = text.trim()
            return runCatching { EventTime.Exact(Instant.parse(trimmed)) }.getOrNull()
                ?: runCatching {
                    EventTime.Exact(LocalDateTime.parse(trimmed).toInstant(zone, TransitionHandler.USE_OFFSET_BEFORE))
                }.getOrNull()
                ?: runCatching { EventTime.DateOnly(LocalDate.parse(trimmed)) }.getOrNull()
        }
    }

    /** Since 1970, in seconds (with a fraction) or in milliseconds. */
    data class Epoch(
        val milliseconds: Boolean,
    ) : TimeFormat {
        override fun parse(
            text: String,
            zone: TimeZone,
            yearFrom: LocalDate?,
        ): EventTime? {
            val match = SINCE_1970.matchEntire(text.trim()) ?: return null
            val [whole, fraction] = match.destructured
            val millis =
                if (milliseconds) {
                    whole.toLongOrNull() ?: return null
                } else {
                    (whole.toLongOrNull() ?: return null) * 1000 +
                        fraction
                            .padEnd(3, '0')
                            .take(3)
                            .ifEmpty { "0" }
                            .toLong()
                }
            return EventTime.Exact(Instant.fromEpochMilliseconds(millis))
        }
    }

    class Pattern(
        val spec: String,
    ) : TimeFormat {
        private val tokens = tokenize(spec)
        private val hasTime = tokens.any { it is Token.Field && it.letter in "Hhms" }

        override fun parse(
            text: String,
            zone: TimeZone,
            yearFrom: LocalDate?,
        ): EventTime? {
            val fields = read(text.trim()) ?: return null
            val date = fields.date(yearFrom) ?: return null
            if (!hasTime) return EventTime.DateOnly(date)
            val hour =
                fields.amPm?.let { pm -> (fields.hour ?: return null) % 12 + if (pm) 12 else 0 } ?: fields.hour ?: return null
            val local =
                runCatching {
                    LocalDateTime(date.year, date.month, date.day, hour, fields.minute, fields.second, fields.nanosecond)
                }.getOrNull() ?: return null
            return EventTime.Exact(fields.offset?.let { local.toInstant(it) } ?: local.toInstant(zone, TransitionHandler.USE_OFFSET_BEFORE))
        }

        private fun read(text: String): Fields? {
            val fields = Fields()
            var at = 0
            for (token in tokens) {
                at =
                    when (token) {
                        is Token.Literal -> if (text.startsWith(token.text, at)) at + token.text.length else return null
                        is Token.Field -> fields.read(token, text, at) ?: return null
                    }
            }
            return fields.takeIf { at == text.length }
        }

        override fun toString() = spec
    }

    companion object {
        /** The format [spec] names. Throws [IllegalArgumentException] if it is no format. */
        fun of(spec: String): TimeFormat =
            when (spec) {
                "iso" -> Iso
                "seconds" -> Epoch(milliseconds = false)
                "milliseconds" -> Epoch(milliseconds = true)
                else -> Pattern(spec)
            }
    }
}

private sealed interface Token {
    data class Literal(
        val text: String,
    ) : Token

    data class Field(
        val letter: Char,
        val count: Int,
    ) : Token
}

private const val LETTERS = "yMdHhmsSaEXZ"

private fun tokenize(pattern: String): List<Token> {
    val tokens = mutableListOf<Token>()
    var at = 0
    while (at < pattern.length) {
        val c = pattern[at]
        when {
            c == '\'' -> {
                val end = pattern.indexOf('\'', at + 1)
                require(end > at) { "the quote in \"$pattern\" isn't closed" }
                tokens += Token.Literal(if (end == at + 1) "'" else pattern.substring(at + 1, end))
                at = end + 1
            }

            c.isLetter() -> {
                require(c in LETTERS) { "\"$pattern\" has the letter '$c', which a date format can't have" }
                var end = at
                while (end < pattern.length && pattern[end] == c) end++
                tokens += Token.Field(c, end - at)
                at = end
            }

            else -> {
                tokens += Token.Literal(c.toString())
                at++
            }
        }
    }
    require(tokens.any { it is Token.Field }) { "\"$pattern\" has no part of a date in it" }
    return tokens
}

private val MONTHS =
    listOf("january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december")

private class Fields {
    var year: Int? = null
    var month = 1
    var day = 1
    var hour: Int? = null
    var minute = 0
    var second = 0
    var nanosecond = 0
    var amPm: Boolean? = null
    var offset: UtcOffset? = null

    /** Reads [token] from [text] at [at]: where it ends, or null if it isn't there. */
    fun read(
        token: Token.Field,
        text: String,
        at: Int,
    ): Int? {
        val cursor = Cursor(text, at)
        return when (token.letter) {
            'y' -> readYear(token, cursor)
            'M' -> if (token.count >= NAMED_MONTH) readMonthName(cursor) else cursor.number(token.count) { month = it }
            'd' -> cursor.number(token.count) { day = it }
            'H', 'h' -> cursor.number(token.count) { hour = it }
            'm' -> cursor.number(token.count) { minute = it }
            's' -> cursor.number(token.count) { second = it }
            'S' -> readFraction(cursor)
            'a' -> readAmPm(cursor)
            'E' -> cursor.letters().takeIf { it.isNotEmpty() }?.let { at + it.length }
            else -> readOffset(cursor)
        }
    }

    private fun readYear(
        token: Token.Field,
        cursor: Cursor,
    ): Int? {
        val short = token.count == 2
        val [value, end] =
            (if (short) cursor.digits(2, 2) else cursor.digits(token.count.coerceAtLeast(YEAR_DIGITS), YEAR_DIGITS)) ?: return null
        year = if (short) CENTURY + value else value
        return end
    }

    private fun readMonthName(cursor: Cursor): Int? {
        val word = cursor.letters().lowercase()
        val index = MONTHS.indexOfFirst { word == it || (word.length >= NAMED_MONTH && it.startsWith(word)) }
        if (index < 0) return null
        month = index + 1
        return cursor.at + word.length
    }

    private fun readFraction(cursor: Cursor): Int? {
        val end = cursor.digits(1, NANO_DIGITS)?.second ?: return null
        nanosecond =
            cursor.text
                .substring(cursor.at, end)
                .padEnd(NANO_DIGITS, '0')
                .toInt()
        return end
    }

    private fun readAmPm(cursor: Cursor): Int? {
        val word = cursor.letters().lowercase()
        amPm =
            when (word) {
                "am" -> false
                "pm" -> true
                else -> return null
            }
        return cursor.at + word.length
    }

    private fun readOffset(cursor: Cursor): Int? {
        val match = OFFSET.matchAt(cursor.text, cursor.at) ?: return null
        val [_, hours, minutes] = match.groupValues
        offset = if (match.value == "Z") UtcOffset.ZERO else UtcOffset.parse("$hours:${minutes.ifEmpty { "00" }}")
        return cursor.at + match.value.length
    }

    fun date(yearFrom: LocalDate?): LocalDate? {
        year?.let { return runCatching { LocalDate(it, month, day) }.getOrNull() }
        val latest = yearFrom ?: return null
        // 29 February comes round at least every eight years.
        return (latest.year downTo latest.year - LEAP_SEARCH_YEARS)
            .asSequence()
            .mapNotNull { runCatching { LocalDate(it, month, day) }.getOrNull() }
            .firstOrNull { it <= latest }
    }
}

/** Where a field starts in the text being read. */
private class Cursor(
    val text: String,
    val at: Int,
) {
    /** The number made of [min] to [max] digits here, and where it ends. */
    fun digits(
        min: Int,
        max: Int,
    ): Pair<Int, Int>? {
        var end = at
        while (end < text.length && end - at < max && text[end].isDigit()) end++
        return if (end - at < min) null else text.substring(at, end).toInt() to end
    }

    /** A number of [count] digits, or one or two if [count] is one; [set] gets it. Where it ends. */
    fun number(
        count: Int,
        set: (Int) -> Unit,
    ): Int? =
        (if (count >= 2) digits(count, count) else digits(1, 2))?.let { [value, end] ->
            set(value)
            end
        }

    fun letters(): String {
        var end = at
        while (end < text.length && text[end].isLetter()) end++
        return text.substring(at, end)
    }
}

private val SINCE_1970 = Regex("""(-?\d+)(?:\.(\d*))?""")

private const val NAMED_MONTH = 3
private const val YEAR_DIGITS = 4
private const val CENTURY = 2000
private const val NANO_DIGITS = 9
private const val LEAP_SEARCH_YEARS = 8

private val OFFSET = Regex("""Z|([+-]\d\d):?(\d\d)?""")

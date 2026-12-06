@file:OptIn(FormatStringsInDatetimeFormats::class)

package com.moneymanager.csvimporter

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.format.DateTimeFormat
import kotlinx.datetime.format.FormatStringsInDatetimeFormats
import kotlinx.datetime.format.byUnicodePattern

/**
 * Parses the dates a strategy's Unicode patterns describe, with the formats compiled once (building a
 * kotlinx-datetime format compiles a parser, which costs far more than the parse). On top of kotlinx-datetime's
 * patterns: `MMM`/`MMMM` read English month names, a time ending `h:mm a` reads a 12-hour clock, and a date
 * pattern without a year reads the date in the year that puts it on or before a reference date. A date or date-time
 * pattern may list alternatives separated by `|` (`dd/MM/yy|d MMM yyyy`), for a source that prints its dates more
 * than one way: the first that reads the value wins.
 */
internal class DateFormats {
    private val dateTimeFormats = HashMap<String, DateTimeFormat<LocalDateTime>>()
    private val dateOnlyFormats = HashMap<String, DateTimeFormat<LocalDate>>()
    private val timeFormats = HashMap<String, DateTimeFormat<LocalTime>>()

    fun dateTime(
        value: String,
        pattern: String,
    ): LocalDateTime = firstReading(pattern) { dateTimeWith(value, it) }

    private fun dateTimeWith(
        value: String,
        pattern: String,
    ): LocalDateTime {
        val [monthText, monthPattern] = withMonthNumbers(value, pattern)
        val [text, numeric] = withTwentyFourHourClock(monthText, monthPattern)
        return dateTimeFormats.getOrPut(numeric) { LocalDateTime.Format { byUnicodePattern(numeric) } }.parse(text)
    }

    fun time(
        value: String,
        pattern: String,
    ): LocalTime {
        val [text, numeric] = withTwentyFourHourClock(value.trim(), pattern)
        return timeFormats.getOrPut(numeric) { LocalTime.Format { byUnicodePattern(numeric) } }.parse(text)
    }

    /**
     * [value] read with [pattern]. A pattern without a year needs [reference]: the date is read in its year, or
     * the year before when that would put it after [reference] (a December row on a January statement).
     */
    fun date(
        value: String,
        pattern: String,
        reference: (() -> LocalDate)? = null,
    ): LocalDate = firstReading(pattern) { dateWith(value, it, reference) }

    // The value read with the first of [pattern]'s alternatives that reads it; the last one's failure when none does.
    private fun <T> firstReading(
        pattern: String,
        read: (String) -> T,
    ): T {
        val alternatives = pattern.split(ALTERNATIVE)
        alternatives.dropLast(1).forEach { alternative -> runCatching { read(alternative) }.onSuccess { return it } }
        return read(alternatives.last())
    }

    private fun dateWith(
        value: String,
        pattern: String,
        reference: (() -> LocalDate)?,
    ): LocalDate {
        val [text, numeric] = withMonthNumbers(value, pattern)
        if (YEAR_FIELD.containsMatchIn(numeric)) return format(numeric).parse(text)
        val referenceDate = requireNotNull(reference?.invoke()) { "Date format '$pattern' has no year and nothing to take one from" }
        val withYear = format("$numeric yyyy")
        val yearBefore = { withYear.parse("$text ${referenceDate.year - 1}") }
        // 29 February in a year that has none: only the year before can be meant.
        val sameYear = runCatching { withYear.parse("$text ${referenceDate.year}") }.getOrElse { return yearBefore() }
        return if (sameYear > referenceDate) yearBefore() else sameYear
    }

    private fun format(pattern: String): DateTimeFormat<LocalDate> =
        dateOnlyFormats.getOrPut(pattern) {
            LocalDate.Format { byUnicodePattern(pattern) }
        }

    private companion object {
        const val ALTERNATIVE = '|'

        // y (year of era) and u (year) are the year fields; quoted literals aside, no other letter stands for one.
        val YEAR_FIELD = Regex("[yu]")
        val MONTH_NAME_FIELD = Regex("M{3,4}")
        val WHITESPACE = Regex("\\s+")
        val MONTH_NAMES =
            Regex(
                "(?<![a-z])(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|" +
                    "sep(?:t(?:ember)?)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)(?![a-z])",
                RegexOption.IGNORE_CASE,
            )

        /**
         * kotlinx-datetime's patterns have no month names, so a pattern with `MMM`/`MMMM` reads the month as a
         * number instead, the value's English month name replaced by that number. Runs of whitespace collapse
         * too, as the pattern's own spacing is single. Other patterns and values are left as they are.
         */
        fun withMonthNumbers(
            value: String,
            pattern: String,
        ): Pair<String, String> {
            if (!MONTH_NAME_FIELD.containsMatchIn(pattern)) return value.trim() to pattern
            val text =
                MONTH_NAMES.replace(value.trim().replace(WHITESPACE, " ")) { match ->
                    val month = MONTH_PREFIXES.indexOf(match.value.take(3).lowercase()) + 1
                    month.toString().padStart(2, '0')
                }
            return text to MONTH_NAME_FIELD.replace(pattern, "MM")
        }

        val MONTH_PREFIXES = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

        val TWELVE_HOUR_PATTERN = Regex("h{1,2}(:.*?)\\s*a$")
        val TWELVE_HOUR_VALUE = Regex("""\b(1[0-2]|0?[1-9])((?::\d{2}){1,2})\s*([ap])m$""", RegexOption.IGNORE_CASE)
        const val HOURS_PER_HALF_DAY = 12

        /**
         * kotlinx-datetime's patterns have no 12-hour clock, so a pattern ending `h:mm a` reads a 24-hour one
         * instead, the value's time rewritten to match. A value that isn't a 12-hour time ("13:00 PM", "17:00")
         * is refused here, as the 24-hour pattern would read some of them.
         */
        fun withTwentyFourHourClock(
            value: String,
            pattern: String,
        ): Pair<String, String> {
            if (!TWELVE_HOUR_PATTERN.containsMatchIn(pattern)) return value to pattern
            val time = requireNotNull(TWELVE_HOUR_VALUE.find(value)) { "'$value' has no 12-hour time" }
            val [hour, rest, marker] = time.destructured
            val offset = if (marker.equals("p", ignoreCase = true)) HOURS_PER_HALF_DAY else 0
            val twentyFourHour = (hour.toInt() % HOURS_PER_HALF_DAY + offset).toString().padStart(2, '0') + rest
            return value.replaceRange(time.range, twentyFourHour) to
                TWELVE_HOUR_PATTERN.replace(pattern) { "HH${it.groupValues[1]}" }
        }
    }
}

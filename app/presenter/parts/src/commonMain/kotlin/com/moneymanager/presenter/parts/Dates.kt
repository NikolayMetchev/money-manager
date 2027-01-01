package com.moneymanager.presenter.parts

import com.moneymanager.dates.monthName
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.Month
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

private val MONTHS = Month.entries.map(::monthName)

private const val SHORT_MONTH = 3

private val ISO = Regex("""(\d{4})-(\d{1,2})-(\d{1,2})""")

// The day comes first, as the banks here write it.
private val NUMBERS = Regex("""(\d{1,2})[/.](\d{1,2})[/.](\d{4})""")
private val WORDS = Regex("""(\d{1,2}) +([A-Za-z]+)\.?( +(\d{4}))?""")
private val TIME = Regex("""(\d{1,2})[:.](\d{2})""")

/** A date as it is written, such as `2 May 2026`, or `2 May` where the year goes without saying. */
fun dateText(
    date: LocalDate,
    withYear: Boolean = true,
): String {
    val dayAndMonth = "${date.day} ${monthName(date.month)}"
    return if (withYear) "$dayAndMonth ${date.year}" else dayAndMonth
}

/** Render a stored ISO day or timestamp. If its day is invalid, show the original text. */
fun dayText(text: String): String = storedDay(text)?.let { dateText(it) } ?: text

/** A stored day with an abbreviated month, such as `30 Nov 2026`. */
fun shortDay(text: String): String = storedDay(text)?.let { "${it.day} ${monthName(it.month).take(SHORT_MONTH)} ${it.year}" } ?: text

/** Such as `March 2026`. */
fun monthText(date: LocalDate): String = "${monthName(date.month)} ${date.year}"

fun monthText(text: String): String = storedDay(text)?.let(::monthText) ?: text

private fun storedDay(text: String): LocalDate? =
    runCatching { LocalDate.parse(text.substringBefore('T').substringBefore(' ')) }.getOrNull()

/**
 * Reads a typed date: `14 March 2026`, `14 Mar`, `14/3/2026` or `2026-03-14`. Without a year it is the one of [today].
 * Null when it isn't a date.
 */
fun typedDate(
    text: String,
    today: LocalDate,
): LocalDate? {
    val trimmed = text.trim()
    ISO.matchEntire(trimmed)?.destructured?.let { [year, month, day] ->
        return dateOf(year.toInt(), month.toInt(), day.toInt())
    }
    NUMBERS.matchEntire(trimmed)?.destructured?.let { [day, month, year] ->
        return dateOf(year.toInt(), month.toInt(), day.toInt())
    }
    val words = WORDS.matchEntire(trimmed) ?: return null
    val [day, name, _, year] = words.destructured
    val month = MONTHS.indexOfFirst { it.equals(name, ignoreCase = true) || it.take(SHORT_MONTH).equals(name, ignoreCase = true) }
    if (month < 0) return null
    return dateOf(year.toIntOrNull() ?: today.year, month + 1, day.toInt())
}

private fun dateOf(
    year: Int,
    month: Int,
    day: Int,
): LocalDate? =
    try {
        LocalDate(year, month, day)
    } catch (_: IllegalArgumentException) {
        null
    }

/** A time to the minute, such as `09:14`. */
fun timeText(time: LocalTime): String = "${time.hour.toString().padStart(2, '0')}:${time.minute.toString().padStart(2, '0')}"

/** A moment where this device is, such as `2 July 2026, 19:40`. */
fun momentText(
    at: Instant,
    zone: TimeZone = TimeZoneContext.System.currentTimeZone(),
): String = at.toLocalDateTime(zone).let { "${dateText(it.date)}, ${timeText(it.time)}" }

/** Reads a typed time, such as `9:14`. Null when it isn't one. */
fun typedTime(text: String): LocalTime? {
    val [hour, minute] = TIME.matchEntire(text.trim())?.destructured ?: return null
    return try {
        LocalTime(hour.toInt(), minute.toInt())
    } catch (_: IllegalArgumentException) {
        null
    }
}

/**
 * What is wrong with a typed date, or null if it is one between [earliest] and [latest]. Nothing typed isn't wrong:
 * the form says what it needs.
 */
fun dateProblem(
    text: String,
    today: LocalDate,
    earliest: LocalDate? = null,
    latest: LocalDate? = null,
): String? {
    if (text.isBlank()) return null
    val date = typedDate(text, today) ?: return "Not a date, such as ${dateText(today)}"
    return when {
        earliest != null && date < earliest -> "Not before ${dateText(earliest)}"
        latest != null && date > latest -> "Not after ${dateText(latest)}"
        else -> null
    }
}

/** What is wrong with a typed time, or null. */
fun timeProblem(text: String): String? = if (text.isBlank() || typedTime(text) != null) null else "Not a time, such as 09:14"

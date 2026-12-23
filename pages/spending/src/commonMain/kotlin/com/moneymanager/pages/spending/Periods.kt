package com.moneymanager.pages.spending

import com.moneymanager.core.queries.DateSpan
import com.moneymanager.pages.parts.dateText
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.minus
import kotlinx.datetime.number
import kotlinx.datetime.plus
import kotlinx.serialization.Serializable

private const val SHORT = 3
private const val MONTHS_OF_YEAR = 12
private const val LAST_OF_DECEMBER = 31

/** What a period is made of. */
@Serializable
enum class PeriodKind(
    val label: String,
) {
    MONTH("Month"),
    YEAR("Year"),
    DATES("Dates"),
}

/** A month, a year, or the days between two dates. [from] and [to] are as `2026-04-01`, both included. */
@Serializable
data class Period(
    val kind: PeriodKind,
    val from: String,
    val to: String,
) {
    val span: DateSpan get() = DateSpan(LocalDate.parse(from), LocalDate.parse(to))

    /** `April 2026`, `2026`, or `1 April 2026 to 20 April 2026`. */
    val title: String
        get() {
            val first = span.from
            return when (kind) {
                PeriodKind.MONTH -> "${monthName(first)} ${first.year}"
                PeriodKind.YEAR -> first.year.toString()
                PeriodKind.DATES -> "${dateText(first)} to ${dateText(span.to)}"
            }
        }

    /** The one before, of the same length. */
    fun previous(): Period = shifted(-1)

    fun next(): Period = shifted(1)

    private fun shifted(steps: Int): Period {
        val first = span.from
        return when (kind) {
            PeriodKind.MONTH -> {
                month(first.plus(DatePeriod(months = steps)))
            }

            PeriodKind.YEAR -> {
                year(first.year + steps)
            }

            PeriodKind.DATES -> {
                val days = (first.daysUntil(span.to) + 1) * steps
                dates(first.plus(days, DateTimeUnit.DAY), span.to.plus(days, DateTimeUnit.DAY))
            }
        }
    }

    companion object {
        fun month(day: LocalDate): Period {
            val first = LocalDate(day.year, day.month, 1)
            return Period(PeriodKind.MONTH, first.toString(), first.plus(DatePeriod(months = 1)).minus(1, DateTimeUnit.DAY).toString())
        }

        fun year(year: Int): Period =
            Period(PeriodKind.YEAR, LocalDate(year, 1, 1).toString(), LocalDate(year, MONTHS_OF_YEAR, LAST_OF_DECEMBER).toString())

        fun dates(
            from: LocalDate,
            to: LocalDate,
        ): Period = Period(PeriodKind.DATES, minOf(from, to).toString(), maxOf(from, to).toString())
    }
}

internal fun monthName(day: LocalDate): String =
    day.month.name
        .lowercase()
        .replaceFirstChar { it.uppercase() }

/** A chart's columns: the twelve months or years that end with the one chosen, oldest first. Dates show months. */
internal fun columnsOf(
    period: Period,
    count: Int,
): List<Period> {
    val last =
        when (period.kind) {
            PeriodKind.YEAR -> period
            else -> Period.month(period.span.to)
        }
    return generateSequence(last) { it.previous() }.take(count).toList().asReversed()
}

/** What stands under a column, and what it is called. */
internal fun columnLabel(period: Period): String {
    val first = period.span.from
    return if (period.kind == PeriodKind.YEAR) first.year.toString() else monthName(first).take(1)
}

/** What a period is compared with, and the words for it: "March", or "1 to 21 March" while it isn't over. */
internal data class Comparison(
    val span: DateSpan,
    val words: String,
    /** Set while [Period] isn't over, such as "April so far, 1 to 21 April". */
    val soFar: String?,
)

internal fun comparisonOf(
    period: Period,
    today: LocalDate,
): Comparison {
    val span = period.span
    val before = period.previous().span
    val running = today >= span.from && today < span.to
    val days = span.from.daysUntil(today)
    val compared =
        if (running) {
            DateSpan(before.from, minOf(before.from.plus(days, DateTimeUnit.DAY), before.to))
        } else {
            before
        }
    val words =
        when {
            !running && period.kind == PeriodKind.MONTH -> monthName(before.from)
            !running && period.kind == PeriodKind.YEAR -> before.from.year.toString()
            else -> range(compared)
        }
    val soFar =
        if (running) {
            val name = if (period.kind == PeriodKind.MONTH) monthName(span.from) else period.title
            "$name so far, ${range(DateSpan(span.from, today))}"
        } else {
            null
        }
    return Comparison(compared, words, soFar)
}

private fun range(span: DateSpan): String {
    val [from, to] = span.from to span.to
    return when {
        from == to -> dateText(from, withYear = false)
        from.year == to.year && from.month.number == to.month.number -> "${from.day} to ${dateText(to, withYear = false)}"
        else -> "${dateText(from, withYear = from.year != to.year)} to ${dateText(to, withYear = from.year != to.year)}"
    }
}

internal fun shortDay(day: LocalDate): String = "${day.day} ${monthName(day).take(SHORT)}"

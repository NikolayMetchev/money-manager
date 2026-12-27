package com.moneymanager.presenter.imports

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.Month
import kotlinx.datetime.minus
import kotlinx.datetime.number
import kotlinx.datetime.plus

/** One source's days in a bar, both included. */
data class CoveredSpan(
    val source: Long,
    val name: String,
    val from: LocalDate,
    val to: LocalDate,
)

/** A stretch of days that [depth] sources cover; two or more are an overlap. */
data class CoveredStretch(
    val from: LocalDate,
    val to: LocalDate,
    val depth: Int,
)

/** Days that no source covers, both included. */
data class CoverageGap(
    val from: LocalDate,
    val to: LocalDate,
)

/** A mark on the line of dates. */
data class AxisTick(
    val day: LocalDate,
    val label: String,
)

private val ONE_DAY = DatePeriod(days = 1)

internal val LocalDate.next: LocalDate get() = plus(ONE_DAY)

internal val LocalDate.previous: LocalDate get() = minus(ONE_DAY)

/** The covered stretches of [spans], in order, each with how many cover it. */
fun coveredStretches(spans: List<CoveredSpan>): List<CoveredStretch> {
    val changes = mutableMapOf<LocalDate, Int>()
    for (span in spans) {
        changes[span.from] = (changes[span.from] ?: 0) + 1
        val after = span.to.next
        changes[after] = (changes[after] ?: 0) - 1
    }
    val stretches = mutableListOf<CoveredStretch>()
    var depth = 0
    var start: LocalDate? = null
    for ([day, change] in changes.entries.sortedBy { it.key }) {
        val from = start
        if (depth > 0 && from != null && from < day) stretches += CoveredStretch(from, day.previous, depth)
        depth += change
        start = day
    }
    return stretches
}

/** The days between the stretches, and after the last one up to [today]. Nothing before the first. */
fun coverageGaps(
    stretches: List<CoveredStretch>,
    today: LocalDate,
): List<CoverageGap> {
    val between =
        stretches.zipWithNext().mapNotNull { [before, after] ->
            CoverageGap(before.to.next, after.from.previous).takeIf { it.from <= it.to }
        }
    val last = stretches.lastOrNull()?.to ?: return between
    return if (last < today) between + CoverageGap(last.next, today) else between
}

private const val YEARS_FOR_YEAR_MARKS = 4
private const val DAYS_IN_A_YEAR = 365
private const val QUARTER = 3

private val SHORT_MONTHS =
    Month.entries.map { month ->
        month.name
            .take(QUARTER)
            .lowercase()
            .replaceFirstChar { it.uppercase() }
    }

/** Marks for the days from [from] to [to]: years over a long time, else the quarters or the months. January says the year. */
fun axisTicks(
    from: LocalDate,
    to: LocalDate,
): List<AxisTick> {
    val days = to.toEpochDays() - from.toEpochDays()
    val every =
        when {
            days >= YEARS_FOR_YEAR_MARKS * DAYS_IN_A_YEAR -> Month.entries.size
            days >= DAYS_IN_A_YEAR -> QUARTER
            else -> 1
        }
    val months = (from.year..to.year).flatMap { year -> (1..Month.entries.size).map { LocalDate(year, it, 1) } }
    return months
        .filter { it > from && it <= to && (it.month.number - 1) % every == 0 }
        .map { AxisTick(it, if (it.month == Month.JANUARY) it.year.toString() else SHORT_MONTHS[it.month.number - 1]) }
}

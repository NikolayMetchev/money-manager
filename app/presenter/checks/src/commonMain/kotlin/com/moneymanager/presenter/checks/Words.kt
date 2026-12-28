package com.moneymanager.presenter.checks

import com.moneymanager.presenter.parts.dateText
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

private val MONTH_NAMES =
    listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")

internal fun dayOf(time: Instant): LocalDate = time.toLocalDateTime(TimeZone.UTC).date

internal fun dayText(time: Instant): String = dateText(dayOf(time))

internal fun dayText(date: String): String = dateText(LocalDate.parse(date))

/** Such as `March 2024`. */
internal fun monthText(date: LocalDate): String = "${MONTH_NAMES[date.month.ordinal]} ${date.year}"

internal fun counted(
    count: Int,
    thing: String,
): String = if (count == 1) "1 $thing" else "$count ${thing}s"

/** Such as `3 Feb`, for the column of dates of a list whose heading says the years. */
internal fun shortDay(date: String): String = LocalDate.parse(date).let { "${it.day} ${MONTH_NAMES[it.month.ordinal].take(SHORT_MONTH)}" }

private const val SHORT_MONTH = 3

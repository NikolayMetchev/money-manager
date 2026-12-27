package com.moneymanager.presenter.history

import com.moneymanager.presenter.parts.dateText
import com.moneymanager.presenter.parts.timeText
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

private const val ISO_DATE_LENGTH = 10

/** When a change happened, where this device is. */
internal fun localTime(
    happenedAt: String,
    zone: TimeZone = TimeZoneContext.System.currentTimeZone(),
): LocalDateTime = Instant.parse(happenedAt).toLocalDateTime(zone)

/** "July 2026". */
internal fun monthText(date: LocalDate): String = dateText(date).substringAfter(' ')

/** "8 May 2026", or what was given if it isn't a date. */
internal fun dayText(text: String): String = runCatching { dateText(LocalDate.parse(text.take(ISO_DATE_LENGTH))) }.getOrDefault(text)

/** "2 July 2026, 19:40". */
internal fun momentText(happenedAt: String): String = localTime(happenedAt).let { "${dateText(it.date)}, ${timeText(it.time)}" }

/** "2 July", with the year where it isn't that of the month above it, which it always is. */
internal fun shortDay(date: LocalDate): String = dateText(date, withYear = false)

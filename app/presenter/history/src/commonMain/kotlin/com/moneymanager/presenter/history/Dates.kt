package com.moneymanager.presenter.history

import com.moneymanager.presenter.parts.dateText
import com.moneymanager.presenter.parts.momentText
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** When a change happened, where this device is. */
internal fun localTime(
    happenedAt: String,
    zone: TimeZone = TimeZoneContext.System.currentTimeZone(),
): LocalDateTime = Instant.parse(happenedAt).toLocalDateTime(zone)

/** "2 July 2026, 19:40". */
internal fun momentText(happenedAt: String): String = momentText(Instant.parse(happenedAt))

/** "2 July", with the year where it isn't that of the month above it, which it always is. */
internal fun shortDay(date: LocalDate): String = dateText(date, withYear = false)

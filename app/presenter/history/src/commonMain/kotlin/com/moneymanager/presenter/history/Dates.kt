package com.moneymanager.presenter.history

import com.moneymanager.presenter.parts.dateText
import com.moneymanager.presenter.parts.momentText
import com.moneymanager.presenter.parts.timeText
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

/** "2 July 2026, 19:40". */
internal fun momentText(at: LocalDateTime): String = "${dateText(at.date)}, ${timeText(at.time)}"

/** From [from] to [to], naming the day once where both are on it. */
internal fun spanText(
    from: LocalDateTime,
    to: LocalDateTime,
): String {
    val start = momentText(from)
    val end = momentText(to)
    return when {
        start == end -> start
        from.date == to.date -> "$start to ${timeText(to.time)}"
        else -> "$start to $end"
    }
}

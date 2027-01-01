package com.moneymanager.apiimporter

import com.moneymanager.domain.model.rules.DEFAULT_OVERLAP_DAYS
import com.moneymanager.domain.model.rules.Window
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/** A stretch of time one request asks about: from [from], up to [to]. */
data class TimeWindow(
    val from: Instant,
    val to: Instant,
)

/** How far before what was downloaded last time a download starts again, for what the server added late. */
val OVERLAP = DEFAULT_OVERLAP_DAYS.days

/**
 * The windows a download asks about, oldest first, up to [now]: from [Window.goBack] days back, or from [Window.overlap]
 * days before [coverage] when that is later. With [Window.days] each window starts at a multiple of that many days since 1970 (the
 * first at the last one before the download starts), so a download asks the same questions whenever it runs, and each spans less
 * than that many days, as servers count the limit inclusively. Without it, one window covers everything.
 */
fun windows(
    window: Window,
    now: Instant,
    coverage: Instant?,
): List<TimeWindow> {
    val earliest = now - window.goBack.days
    val start = coverage?.let { maxOf(earliest, it - window.overlap.days) } ?: earliest
    if (start >= now) return emptyList()
    val length = window.days?.days ?: return listOf(TimeWindow(start, now))
    val lengthMillis = length.inWholeMilliseconds
    val windows = mutableListOf<TimeWindow>()
    var from = Instant.fromEpochMilliseconds(start.toEpochMilliseconds() / lengthMillis * lengthMillis)
    while (from < now) {
        val boundary = Instant.fromEpochMilliseconds((from.toEpochMilliseconds() / lengthMillis + 1) * lengthMillis)
        val to = minOf(boundary - 1.milliseconds, now)
        windows += TimeWindow(from, to)
        from = boundary
    }
    return windows
}

/** [instant] as a request's [Window.format] writes it. */
fun windowText(
    instant: Instant,
    format: String,
): String =
    when (format) {
        "seconds" -> instant.epochSeconds.toString()
        "milliseconds" -> instant.toEpochMilliseconds().toString()
        "date" -> instant.toLocalDateTime(TimeZone.UTC).date.toString()
        else -> Instant.fromEpochSeconds(instant.epochSeconds).toString()
    }

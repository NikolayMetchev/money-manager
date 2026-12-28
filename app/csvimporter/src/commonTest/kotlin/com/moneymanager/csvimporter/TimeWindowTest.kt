package com.moneymanager.csvimporter

import com.moneymanager.apiimporter.OVERLAP
import com.moneymanager.apiimporter.TimeWindow
import com.moneymanager.apiimporter.windowText
import com.moneymanager.apiimporter.windows
import com.moneymanager.domain.model.rules.Window
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

class TimeWindowTest {
    private val now = Instant.fromEpochMilliseconds(1_700_000_000_000L)
    private val weekly = Window(from = "from", to = "to", days = 7, goBack = 365)

    @Test
    fun `without coverage the windows reach back as far as the request goes`() {
        val windows = windows(weekly, now, null)

        val lookback = now - 365.days
        assertTrue(windows.first().from <= lookback)
        assertTrue(windows.first().from > lookback - 7.days)
        assertEquals(now, windows.last().to)
    }

    @Test
    fun `coverage starts the windows a week before it`() {
        val coverage = now - 30.days

        val windows = windows(weekly, now, coverage)

        val start = coverage - OVERLAP
        assertTrue(windows.first().from <= start, "the first window covers the overlap")
        assertTrue(windows.first().from > start - 7.days, "and reaches no further back than one window")
        assertEquals(now, windows.last().to)
        assertTrue(windows.size < windows(weekly, now, null).size)
    }

    @Test
    fun `coverage older than how far the request goes back changes nothing`() {
        assertEquals(windows(weekly, now, null).map { it.from }, windows(weekly, now, now - 3650.days).map { it.from })
    }

    @Test
    fun `without days one window covers everything`() {
        val single = weekly.copy(days = null)
        val coverage = now - 30.days

        assertEquals(listOf(TimeWindow(now - 365.days, now)), windows(single, now, null))
        assertEquals(listOf(TimeWindow(coverage - OVERLAP, now)), windows(single, now, coverage))
    }

    @Test
    fun `windows start at multiples of their length so a later download asks the same questions`() {
        val full = windows(weekly, now, null)
        val later = windows(weekly, now, now - 30.days)

        assertTrue(later.dropLast(1).all { it in full })
    }

    @Test
    fun `every window spans less than its length`() {
        val length = 7.days.inWholeMilliseconds
        val aligned = Instant.fromEpochMilliseconds(now.toEpochMilliseconds() / length * length)

        for (end in listOf(now, aligned)) {
            for (window in windows(weekly, end, null)) {
                val span = (window.to - window.from).inWholeMilliseconds
                assertTrue(span < length, "$window spans $span")
            }
        }
    }

    @Test
    fun `dates are written as the request asks`() {
        val at = Instant.parse("2026-06-01T12:30:45.123Z")

        assertEquals("2026-06-01T12:30:45Z", windowText(at, "iso"))
        assertEquals("1780317045", windowText(at, "seconds"))
        assertEquals("1780317045123", windowText(at, "milliseconds"))
        assertEquals("2026-06-01", windowText(at, "date"))
    }
}

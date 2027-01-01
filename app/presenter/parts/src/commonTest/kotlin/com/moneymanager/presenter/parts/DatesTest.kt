package com.moneymanager.presenter.parts

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.asTimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

private val TODAY = LocalDate(2026, 5, 20)

class DatesTest {
    @Test
    fun a_date_is_written_in_words() {
        assertEquals("2 May 2026", dateText(LocalDate(2026, 5, 2)))
        assertEquals("28 April", dateText(LocalDate(2026, 4, 28), withYear = false))
    }

    @Test
    fun a_stored_day_or_timestamp_uses_the_written_day() {
        assertEquals("14 March 2026", dayText("2026-03-14"))
        assertEquals("14 March 2026", dayText("2026-03-14T23:59:00Z"))
        assertEquals("14 Mar 2026", shortDay("2026-03-14T23:59:00Z"))
        assertEquals("March 2026", monthText("2026-03-14"))
    }

    @Test
    fun a_moment_is_written_with_its_time_where_the_device_is() {
        val moment = Instant.parse("2026-03-14T23:05:59Z")
        assertEquals("14 March 2026, 23:05", momentText(moment, TimeZone.UTC))
        assertEquals("15 March 2026, 01:05", momentText(moment, UtcOffset(hours = 2).asTimeZone()))
    }

    @Test
    fun an_invalid_stored_day_is_shown_as_written() {
        for (text in listOf("", "unknown", "2026-02-30")) {
            assertEquals(text, dayText(text))
            assertEquals(text, shortDay(text))
            assertEquals(text, monthText(text))
        }
    }

    @Test
    fun a_date_is_read_however_it_is_usually_typed() {
        for (text in listOf("14 March 2026", "14 mar 2026", "14 Mar. 2026", "14/3/2026", "14.03.2026", "2026-03-14", "14 March")) {
            assertEquals(LocalDate(2026, 3, 14), typedDate(text, TODAY), text)
        }
        for (wrong in listOf("", "31/4/2026", "14 Smarch", "3/14/2026", "14/3/26", "yesterday")) {
            assertNull(typedDate(wrong, TODAY), wrong)
        }
    }

    @Test
    fun a_time_is_read_to_the_minute() {
        assertEquals(LocalTime(9, 14), typedTime("9:14"))
        assertEquals("09:14", timeText(LocalTime(9, 14, 33)))
        assertNull(typedTime("25:00"))
        assertNull(typedTime("9"))
    }

    @Test
    fun a_date_outside_the_limits_is_said_and_never_moved_into_them() {
        val earliest = LocalDate(2026, 3, 10)
        val latest = LocalDate(2026, 3, 12)
        assertNull(dateProblem("", TODAY, earliest, latest))
        assertNull(dateProblem("12 March 2026", TODAY, earliest, latest))
        assertEquals("Not before 10 March 2026", dateProblem("9 March", TODAY, earliest, latest))
        assertEquals("Not after 12 March 2026", dateProblem("13 March", TODAY, earliest, latest))
        assertEquals("Not a date, such as 20 May 2026", dateProblem("soon", TODAY))
        assertEquals("Not a time, such as 09:14", timeProblem("noon"))
    }
}

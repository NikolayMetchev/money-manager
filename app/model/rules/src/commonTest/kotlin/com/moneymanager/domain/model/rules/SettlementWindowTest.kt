package com.moneymanager.domain.model.rules

import com.moneymanager.domain.model.calendar.CombinedCalendar
import com.moneymanager.domain.model.calendar.HolidayCalendar
import com.moneymanager.domain.model.calendar.WeekendOnlyCalendar
import com.moneymanager.domain.model.calendar.testing.TestHolidayCalendars
import kotlinx.datetime.DayOfWeek
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

class SettlementWindowTest {
    private val london = TestHolidayCalendars.LONDON
    private val threeDays = SettlementWindow.BusinessDays(3)

    private fun at(text: String) = Instant.parse(text)

    @Test
    fun `an elapsed window is clock time on any calendar`() {
        val window = SettlementWindow.Elapsed(3600)
        assertTrue(window.contains(at("2021-04-01T10:00:00Z"), at("2021-04-01T11:00:00Z"), london))
        assertFalse(window.contains(at("2021-04-01T11:00:01Z"), at("2021-04-01T10:00:00Z"), london))
    }

    @Test
    fun `three business days span Easter in London in either order`() {
        val thursday = at("2021-04-01T09:00:00Z")
        val easterMonday = at("2021-04-05T09:00:00Z")
        assertTrue(threeDays.contains(thursday, easterMonday, london))
        assertTrue(threeDays.contains(easterMonday, thursday, london))
        // Saturday and Sunday off only: Good Friday and Easter Monday count, Monday is the 2nd business day.
        assertTrue(threeDays.contains(thursday, easterMonday, WeekendOnlyCalendar))
        assertFalse(SettlementWindow.BusinessDays(1).contains(thursday, easterMonday, WeekendOnlyCalendar))
        assertTrue(SettlementWindow.BusinessDays(0).contains(thursday, easterMonday, london))
    }

    @Test
    fun `three business days reject the same movement a week later`() {
        assertFalse(threeDays.contains(at("2021-06-07T09:00:00Z"), at("2021-06-14T09:00:00Z"), london))
        assertTrue(threeDays.contains(at("2021-06-07T09:00:00Z"), at("2021-06-10T22:00:00Z"), london))
        // 23:30 UTC on the 10th is already the 11th in London (BST).
        assertFalse(threeDays.contains(at("2021-06-07T09:00:00Z"), at("2021-06-10T23:30:00Z"), london))
    }

    @Test
    fun `ranges meet when they overlap or their nearest ends are in the window`() {
        val window = SettlementWindow.Elapsed(60)
        val start = at("2021-04-01T10:00:00Z")
        assertTrue(window.meets(start, at("2021-04-01T12:00:00Z"), at("2021-04-01T11:00:00Z"), null, london))
        assertTrue(window.meets(start, null, at("2021-04-01T10:01:00Z"), null, london))
        assertTrue(window.meets(at("2021-04-01T10:01:00Z"), null, at("2021-04-01T09:00:00Z"), start, london))
        assertFalse(window.meets(start, null, at("2021-04-01T10:01:01Z"), null, london))
    }

    @Test
    fun `widening covers every instant the window could match`() {
        val from = at("2021-04-01T09:00:00Z")
        val range = assertNotNull(threeDays.widen(from, from, london))
        assertTrue(at("2021-03-29T00:00:00Z") in range)
        assertTrue(at("2021-04-08T22:59:59Z") in range)
        for (hours in -400..400) {
            val other = from + hours.hours
            if (threeDays.contains(from, other, london)) assertTrue(other in range, "$other")
        }
        assertEquals(at("2021-04-01T08:00:00Z")..at("2021-04-01T10:00:00Z"), SettlementWindow.Elapsed(3600).widen(from, from, london))
    }

    @Test
    fun `widening on a calendar in another zone still covers every instant the pair calendar matches`() {
        val newYork = HolidayCalendar("USNY", "New York", "America/New_York")
        val sydney = HolidayCalendar("AUSY", "Sydney", "Australia/Sydney")
        // The strictest calendar reads dates in Sydney; a pair of New York accounts reads them in New York.
        val strictest = CombinedCalendar(listOf(sydney, newYork))
        val start = at("2025-02-03T00:00:00Z")
        for (days in 0..3) {
            val window = SettlementWindow.BusinessDays(days)
            for (step in 0..<(14 * 24 / 5)) {
                val record = start + (step * 5).hours
                val range = assertNotNull(window.widen(record, record, strictest))
                for (hours in -300..300) {
                    val other = record + hours.hours
                    if (window.contains(record, other, newYork)) assertTrue(other in range, "$days days: $record and $other")
                }
            }
        }
    }

    @Test
    fun `a zero-day window reaches back from a weekend to the Friday before it`() {
        val friday = at("2025-02-07T17:00:00Z")
        val sunday = at("2025-02-09T12:00:00Z")
        val window = SettlementWindow.BusinessDays(0)
        assertTrue(window.contains(friday, sunday, london))
        assertTrue(friday in assertNotNull(window.widen(sunday, sunday, london)))
    }

    @Test
    fun `business days have no bound without a calendar or on one that never opens`() {
        val from = at("2021-04-01T09:00:00Z")
        val neverOpen = HolidayCalendar("XXNO", "Never open", "UTC", weekend = DayOfWeek.entries.toList())
        assertNull(threeDays.widen(from, from, null))
        assertNull(threeDays.widen(from, from, neverOpen))
        assertNotNull(SettlementWindow.Elapsed(3600).widen(from, from, null))
    }

    @Test
    fun `windows serialize by kind`() {
        val windows = listOf(SettlementWindow.Elapsed(300), threeDays)
        val json = Json.encodeToString(windows)
        assertEquals("""[{"type":"elapsed","seconds":300},{"type":"businessDays","days":3}]""", json)
        assertEquals(windows, Json.decodeFromString<List<SettlementWindow>>(json))
    }
}

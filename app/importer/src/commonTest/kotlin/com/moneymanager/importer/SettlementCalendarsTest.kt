package com.moneymanager.importer

import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.calendar.WeekendOnlyCalendar
import com.moneymanager.domain.model.calendar.testing.TestHolidayCalendars
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SettlementCalendarsTest {
    private val london = TestHolidayCalendars.LONDON

    @Test
    fun `a location with no installed calendar leaves nothing to bound by and fails only its own pairs`() {
        val calendars = SettlementCalendars(mapOf(AccountId(1) to london.id, AccountId(2) to "XXGONE"), london.id, listOf(london))
        assertNull(calendars.strictest)
        assertEquals(london, calendars.forAccounts(listOf(AccountId(1), AccountId(3))))
        assertFailsWith<IllegalStateException> { calendars.forAccounts(listOf(AccountId(2))) }
    }

    @Test
    fun `every installed location makes a strictest calendar`() {
        assertNotNull(SettlementCalendars(mapOf(AccountId(1) to london.id), london.id, listOf(london)).strictest)
        assertEquals(WeekendOnlyCalendar, SettlementCalendars.WEEKENDS_ONLY.strictest)
    }
}

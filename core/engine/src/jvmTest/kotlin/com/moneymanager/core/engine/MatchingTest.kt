package com.moneymanager.core.engine

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class MatchingTest {
    @Test
    fun `explicit windows override defaults and combine in either direction`() {
        assertEquals(1, matchingWindow(null, 1))
        assertEquals(1, matchingWindow(1, null))
        assertEquals(3, matchingWindow(3, 1))
        assertEquals(3, matchingWindow(1, 3))
        assertEquals(1, businessDaysApart(LocalDate.parse("2026-12-04"), LocalDate.parse("2026-12-07"), 3))
    }
}

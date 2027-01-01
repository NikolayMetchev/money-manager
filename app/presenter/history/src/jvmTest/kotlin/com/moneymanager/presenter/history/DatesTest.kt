package com.moneymanager.presenter.history

import kotlinx.datetime.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals

class DatesTest {
    private val from = LocalDateTime(2026, 6, 30, 9, 5)

    @Test
    fun `a span within one minute is one moment`() {
        assertEquals("30 June 2026, 09:05", spanText(from, from))
    }

    @Test
    fun `a span within one day names the day once`() {
        assertEquals("30 June 2026, 09:05 to 19:40", spanText(from, LocalDateTime(2026, 6, 30, 19, 40)))
    }

    @Test
    fun `a span across days names both`() {
        assertEquals("30 June 2026, 09:05 to 2 July 2026, 19:40", spanText(from, LocalDateTime(2026, 7, 2, 19, 40)))
    }
}

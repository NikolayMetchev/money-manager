package com.moneymanager.ui.screens.settings

import kotlin.test.Test
import kotlin.test.assertEquals

class DatabaseSizePercentageTest {
    @Test
    fun truncatesToOneDecimalPlace() {
        assertEquals("33.3%", formatPercentage(1, 3))
        assertEquals("0.0%", formatPercentage(0, 0))
    }
}

package com.moneymanager.ui.screens.transactions

import com.moneymanager.presenter.transactions.TransactionRange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Instant

class TransactionDateRangeTest {
    @Test
    fun `no range is inactive and keeps every row`() {
        val range = TransactionDateRange()
        assertFalse(range.isActive)
        assertEquals(TransactionRange(), range.toRange())
    }

    @Test
    fun `the to bound becomes an exclusive end just after it so it stays inclusive`() {
        val from = Instant.fromEpochSeconds(20)
        val to = Instant.fromEpochSeconds(100)
        val range = TransactionDateRange(from = from, to = to)
        assertTrue(range.isActive)
        val expected = TransactionRange(from, to + 1.nanoseconds)
        assertEquals(expected, range.toRange())
    }
}

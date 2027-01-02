package com.moneymanager.observationmatcher

import com.moneymanager.domain.model.SourceKey
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class BoundsTest {
    @Test
    fun `the holidays of every place count however the records of the places are ordered`() {
        val first = setOf(LocalDate(2026, 6, 2))
        val second = setOf(LocalDate(2026, 6, 3))
        val records = listOf(first, first, second, first).map { record(it) }
        val bounds = Bounds(records)
        val monday = LocalDate(2026, 6, 1).toEpochDays()

        assertEquals(Bounds(listOf(record(first + second))).to(monday), bounds.to(monday))
        assertNotEquals(Bounds(listOf(record(first))).to(monday), bounds.to(monday))
    }

    private fun record(holidays: Set<LocalDate>) = Record(SourceKey("source"), "2026-06-01", "", emptyList(), holidays = holidays)
}

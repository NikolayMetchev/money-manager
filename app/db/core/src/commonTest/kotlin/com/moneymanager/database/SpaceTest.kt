package com.moneymanager.database

import com.moneymanager.test.database.testLedgers
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpaceTest {
    @Test
    fun the_size_is_told_in_parts_with_the_largest_first() =
        runTest {
            val ledgers = testLedgers()
            try {
                ledgers.store.open(ledgers.location).use { ledger ->
                    // Some SQLite builds have no dbstat, and then it can't be said.
                    val parts = ledger.spaceUsed() ?: return@use

                    assertTrue(parts.all { it.second > 0 })
                    assertEquals(parts.sortedByDescending { it.second }, parts)
                    assertTrue(parts.sumOf { it.second } <= ledger.sizeBytes())
                    assertTrue(parts.any { it.first == SpacePart.TRANSACTIONS })
                }
            } finally {
                ledgers.delete()
            }
        }
}

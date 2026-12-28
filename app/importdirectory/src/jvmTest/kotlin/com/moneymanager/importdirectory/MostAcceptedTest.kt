package com.moneymanager.importdirectory

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MostAcceptedTest {
    private val items = List(1000) { listOf(it) }

    @Test
    fun `a few refused items among many cost few tries`() =
        runTest {
            var tries = 0

            val accepted =
                mostAccepted(emptyList(), items, { all, item -> all + item }) { all, _ ->
                    tries++
                    3 !in all && 700 !in all
                }

            assertEquals((0..999) - setOf(3, 700), accepted)
            assertTrue(tries < 50, "$tries tries")
        }

    @Test
    fun `an item refused beside an earlier one is the one left out`() =
        runTest {
            val accepted =
                mostAccepted(emptyList(), items.take(8), { all, item -> all + item }) { all, _ ->
                    !(2 in all && 5 in all)
                }

            assertEquals(listOf(0, 1, 2, 3, 4, 6, 7), accepted)
        }
}

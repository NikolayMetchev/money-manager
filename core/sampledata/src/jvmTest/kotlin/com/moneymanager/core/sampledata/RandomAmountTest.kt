package com.moneymanager.core.sampledata

import com.moneymanager.bigdecimal.BigDecimal
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RandomAmountTest {
    @Test
    fun `random amounts have no more decimals than their asset`() {
        val random = Random(42)
        for (decimals in listOf(0, 2, 3, 18)) {
            repeat(500) {
                val amount = randomAmount(random, decimals, 0, 10_000)
                assertTrue(amount.toString().substringAfter('.', "").length <= decimals, "$amount")
                assertEquals(amount, BigDecimal(amount.toString()))
            }
        }
    }

    @Test
    fun `a random amount of an asset without decimals has no fraction`() {
        val random = Random(7)
        repeat(200) {
            val amount = randomAmount(random, 0, 1, 5_000).toString()
            assertTrue('.' !in amount, "$amount must be whole")
        }
    }

    @Test
    fun `random amounts are always positive`() {
        val random = Random(1)
        for (decimals in listOf(0, 2, 3, 18)) {
            repeat(200) {
                val amount = randomAmount(random, decimals, if (decimals > 0) 0 else 1, 3)
                assertTrue(amount > BigDecimal.ZERO, "$amount must be more than nothing")
            }
        }
    }
}

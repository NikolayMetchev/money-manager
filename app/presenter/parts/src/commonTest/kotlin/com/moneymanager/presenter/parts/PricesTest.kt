package com.moneymanager.presenter.parts

import com.moneymanager.bigdecimal.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PricesTest {
    private fun price(
        gave: String,
        got: String,
    ) = priceSentence(BigDecimal(gave), "GBP", BigDecimal(got), "EUR")

    @Test
    fun `a price is said for one of whichever makes it one or more`() {
        assertEquals("1 GBP was 1.15 EUR", price("100", "115"))
        assertEquals("1 EUR was 2,000 GBP", price("100", "0.05"))
        assertEquals("1 GBP was 1.33333 EUR", price("-3", "4"))
        assertEquals("1 GBP was 1 EUR", price("7", "7"))
        assertNull(price("0", "7"))
    }

    @Test
    fun `the largest of each asset come before the second of any`() {
        val amounts = (1..20).map { "SMALL$it" to "0.00$it" } + ("BNB" to "3") + ("BNB" to "2")
        val shown = largest(amounts, { it.first }, { BigDecimal(it.second) })
        assertEquals(MOST_AMOUNTS, shown.size)
        assertEquals(true, 20 in shown)
        assertEquals(false, 21 in shown)
        assertEquals((0 until 10).toList(), largest((1..10).toList(), { "GBP" }, { BigDecimal(it) }))
        assertEquals((5 until 15).toList(), largest((1..15).toList(), { "GBP" }, { BigDecimal(it) }))
    }
}

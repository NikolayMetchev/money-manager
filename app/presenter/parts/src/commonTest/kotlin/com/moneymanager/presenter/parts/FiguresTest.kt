package com.moneymanager.presenter.parts

import com.moneymanager.bigdecimal.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FiguresTest {
    @Test
    fun out_has_a_minus_and_in_has_a_plus() {
        assertEquals("−47.30 GBP", figure(BigDecimal("-47.3"), "GBP", decimals = 2).toString())
        val paid = figure(BigDecimal("1850"), "GBP", decimals = 2)
        assertEquals("+1,850.00 GBP", paid.toString())
        assertTrue(paid.comesIn)
    }

    @Test
    fun a_balance_has_only_a_minus_and_a_moved_amount_no_sign() {
        assertEquals("−640.00", figure(BigDecimal("-640"), "GBP", 2, Signs.BALANCE).number)
        assertEquals("1,240.50", figure(BigDecimal("1240.5"), "GBP", 2, Signs.BALANCE).number)
        val moved = figure(BigDecimal("-200"), "GBP", 2, Signs.NONE)
        assertEquals("200.00", moved.number)
        assertFalse(moved.comesIn)
        assertEquals("0.00", figure(BigDecimal("0"), "GBP", 2).number)
    }

    @Test
    fun every_decimal_of_a_coin_is_kept() {
        assertEquals("+1,234,567.000000000000000001", figure(BigDecimal("1234567.000000000000000001"), "ETH").number)
        assertEquals("0.25", figure(BigDecimal("0.250"), "BTC", signs = Signs.BALANCE).number)
    }

    @Test
    fun a_typed_amount_is_read_and_a_comma_is_never_a_decimal_point() {
        assertEquals(TypedAmount.Amount(BigDecimal("1240.50")), typedAmount(" 1,240.50 "))
        assertEquals(TypedAmount.Amount(BigDecimal("0.5")), typedAmount(".5"))
        assertEquals(TypedAmount.Amount(BigDecimal("64")), typedAmount("64."))
        assertEquals(TypedAmount.Empty, typedAmount("  "))
        for (wrong in listOf("1,5", "12,34.00", "ten", "1.2.3", "-4", "0.0000000000000000001")) {
            assertTrue(typedAmount(wrong) is TypedAmount.Wrong, wrong)
        }
        assertEquals(TypedAmount.Amount(BigDecimal("-2")), typedAmount("−2.00", signed = true))
    }
}

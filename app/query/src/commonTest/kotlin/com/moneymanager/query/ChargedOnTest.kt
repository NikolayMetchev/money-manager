package com.moneymanager.query

import kotlin.test.Test
import kotlin.test.assertEquals

class ChargedOnTest {
    private fun line(
        line: Long,
        isFee: Boolean,
        vararg items: String,
    ) = items.map { LineItem(line, record = 1, leg = line, isFee = isFee, item = it) }

    @Test
    fun `each fee is charged on the amount that came from its item`() {
        val items =
            line(1, false, "7 \$.d[0]", "7 \$.d[0].amount") +
                line(2, false, "7 \$.d[1]", "7 \$.d[1].amount") +
                // What was received for both came from both, so neither fee is charged on it.
                line(3, false, "7 \$.d[0]", "7 \$.d[0].received", "7 \$.d[1]", "7 \$.d[1].received") +
                line(4, true, "7 \$.d[0]", "7 \$.d[0].fee") +
                line(5, true, "7 \$.d[1]", "7 \$.d[1].fee")

        assertEquals(mapOf(4L to 1L, 5L to 2L), chargedOn(items))
    }

    @Test
    fun `a fee that two amounts came with is not paired`() {
        val items = line(1, false, "0:4") + line(2, false, "0:4") + line(3, true, "0:4")

        assertEquals(emptyMap(), chargedOn(items))
    }
}

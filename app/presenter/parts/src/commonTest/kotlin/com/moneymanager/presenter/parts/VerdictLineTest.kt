package com.moneymanager.presenter.parts

import kotlin.test.Test
import kotlin.test.assertEquals

class VerdictLineTest {
    @Test
    fun what_is_wrong_is_read_first_and_what_nothing_says_last() {
        val lines =
            listOf(
                VerdictLine(Standing.NOT_CHECKED, "nothing says"),
                VerdictLine(Standing.AGREES, "agrees"),
                VerdictLine(Standing.UNEXPLAINED, "unexplained"),
                VerdictLine(Standing.DIFFERS, "first of two"),
                VerdictLine(Standing.DIFFERS, "second of two"),
            )

        assertEquals(
            listOf("first of two", "second of two", "unexplained", "agrees", "nothing says"),
            lines.worstFirst().map { it.says },
        )
    }
}

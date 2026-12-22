package com.moneymanager.core.cloud

import kotlin.test.Test
import kotlin.test.assertEquals

class StandingTest {
    @Test
    fun the_marks_say_what_to_do() {
        assertEquals(Standing.SAME, standing("a", "a", listOf("a")))
        assertEquals(Standing.SAME, standing("b", "a", listOf("b")))
        assertEquals(Standing.UPLOAD, standing("b", "a", listOf("a")))
        assertEquals(Standing.DOWNLOAD, standing("a", "a", listOf("b")))
        assertEquals(Standing.BOTH_CHANGED, standing("b", "a", listOf("c")))
        assertEquals(Standing.BOTH_CHANGED, standing("b", null, listOf("c")))
        assertEquals(Standing.UPLOAD, standing("a", "a", emptyList()))
        assertEquals(Standing.BOTH_CHANGED, standing("a", "a", listOf("a", "b")))
    }

    @Test
    fun a_copy_that_another_replaced_is_not_counted() {
        val old = CloudCopy("1", NAME, "a", emptyList(), 1)
        val new = CloudCopy("2", NAME, "b", listOf("a"), 1)
        val other = CloudCopy("3", NAME, "c", listOf("a"), 1)

        assertEquals(listOf(new), listOf(old, new).current())
        assertEquals(listOf(new, other), listOf(old, new, other).current())
    }
}

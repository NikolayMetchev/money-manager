package com.moneymanager.remotestorage.sync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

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
        val old = copy("1", "a", emptyList())
        val new = copy("2", "b", listOf("a"))
        val other = copy("3", "c", listOf("a"))

        assertEquals(listOf(new), listOf(old, new).current())
        assertEquals(listOf(new, other), listOf(old, new, other).current())
    }

    private fun copy(
        fileId: String,
        mark: String,
        replaces: List<String>,
    ) = CloudCopy(fileId, NAME, mark, replaces, 1, "a device", Instant.fromEpochMilliseconds(0))
}

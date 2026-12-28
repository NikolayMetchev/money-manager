package com.moneymanager.computername

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ComputersNameTest {
    @Test
    fun a_computer_always_has_a_name_on_one_line() {
        val name = computersName()

        assertTrue(name.isNotBlank())
        assertEquals(1, name.lines().size)
    }
}

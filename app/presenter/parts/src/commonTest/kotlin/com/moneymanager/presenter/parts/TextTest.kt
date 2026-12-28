package com.moneymanager.presenter.parts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TextTest {
    @Test
    fun a_query_is_looked_for_in_every_text_whatever_the_case() {
        assertTrue(matchesQuery("  ", "Apple"))
        assertTrue(matchesQuery("AN", "Apple", "Banana"))
        assertFalse(matchesQuery("pear", "Apple", "Banana"))
    }

    @Test
    fun only_names_with_the_suffix_are_offered() {
        assertEquals(listOf("home.db", "Work.db"), namesWith(listOf("Work.db", "home.db", "notes.txt"), ".db"))
    }

    @Test
    fun a_new_name_gets_the_suffix_once_and_a_blank_one_is_refused() {
        assertEquals("budget.db", newName("  budget  ", ".db"))
        assertEquals("budget.db", newName("budget.db", ".db"))
        assertNull(newName(" ", ".db"))
    }
}

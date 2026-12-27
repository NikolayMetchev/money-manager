package com.moneymanager.presenter.core

import kotlin.test.Test
import kotlin.test.assertEquals

class PersonFilterTest {
    private val people = listOf(PersonChoice(1, "Jo", favourite = true), PersonChoice(2, "Sam", favourite = false))

    @Test
    fun it_starts_with_the_favourites() {
        assertEquals(setOf(1L), filteredPeople(null, people))
    }

    @Test
    fun what_was_chosen_holds_and_everyone_can_be_chosen() {
        assertEquals(setOf(2L), filteredPeople(setOf(2L), people))
        assertEquals(emptySet(), filteredPeople(emptySet(), people))
    }

    @Test
    fun someone_who_is_gone_is_left_out_of_what_was_chosen() {
        assertEquals(setOf(2L), filteredPeople(setOf(2L, 9L), people))
        assertEquals(setOf(1L), filteredPeople(setOf(9L), people))
    }

    @Test
    fun what_is_left_out_is_said() {
        assertEquals(emptyList(), leftOutByPerson(0, 0))
        assertEquals(listOf("1 account has no owner"), leftOutByPerson(1, 0))
        assertEquals(
            listOf("3 accounts have no owner", "2 accounts of other people are left out"),
            leftOutByPerson(3, 2),
        )
    }
}

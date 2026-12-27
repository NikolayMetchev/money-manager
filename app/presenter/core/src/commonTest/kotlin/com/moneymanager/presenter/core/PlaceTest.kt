package com.moneymanager.presenter.core

import kotlin.test.Test
import kotlin.test.assertEquals

class PlaceTest {
    @Test
    fun a_small_screen_shows_four_places_and_the_rest_behind_more() {
        assertEquals(
            listOf(Place.ACCOUNTS, Place.TRANSACTIONS, Place.PAY, Place.TO_DO),
            Place.entries.filter { it.onSmallScreens },
        )
    }

    @Test
    fun the_app_opens_with_overview() {
        assertEquals(Place.OVERVIEW, Place.FIRST)
    }
}

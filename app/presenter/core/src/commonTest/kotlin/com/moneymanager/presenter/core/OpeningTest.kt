package com.moneymanager.presenter.core

import com.moneymanager.credentialvault.testing.InMemoryLocalSettings
import kotlin.test.Test
import kotlin.test.assertEquals

class OpeningTest {
    private val settings = InMemoryLocalSettings()
    private val memory = DeviceMemory(settings)

    @Test
    fun without_a_database_one_is_chosen_first() {
        assertEquals(Opening.NoDatabase, opening(hasDatabase = false, isSetUp = false, memory))
    }

    @Test
    fun a_database_that_is_not_set_up_leads_to_the_wizard() {
        memory.device[LAST_PLACE] = Place.SOURCES

        assertEquals(Opening.NotSetUp, opening(hasDatabase = true, isSetUp = false, memory))
    }

    @Test
    fun the_app_opens_where_it_was_left() {
        memory.device[LAST_PLACE] = Place.SOURCES

        assertEquals(Opening.At(Place.SOURCES), opening(hasDatabase = true, isSetUp = true, DeviceMemory(settings)))
    }

    @Test
    fun with_no_place_remembered_it_opens_with_overview() {
        assertEquals(Opening.At(Place.OVERVIEW), opening(hasDatabase = true, isSetUp = true, memory))
    }

    @Test
    fun a_place_that_is_not_known_leads_to_overview() {
        settings.putString("v2.device.place", "\"DASHBOARD\"")

        assertEquals(Opening.At(Place.OVERVIEW), opening(hasDatabase = true, isSetUp = true, memory))
    }

    @Test
    fun the_wizard_ends_in_overview_whatever_was_open_before() {
        memory.device[LAST_PLACE] = Place.SOURCES

        assertEquals(Opening.At(Place.OVERVIEW), afterWizard(memory))
        assertEquals(Opening.At(Place.OVERVIEW), opening(hasDatabase = true, isSetUp = true, memory))
    }
}

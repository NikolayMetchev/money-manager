package com.moneymanager.presenter.core

import com.moneymanager.credentialvault.testing.InMemoryLocalSettings
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.serializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class DeviceMemoryTest {
    private val settings = InMemoryLocalSettings()
    private val memory = DeviceMemory(settings)
    private val owners = Remembered("accounts.owners", SetSerializer(Long.serializer()), emptySet())

    @Test
    fun a_value_is_there_the_next_time() {
        memory.device[APPEARANCE] = Appearance.DARK

        assertEquals(Appearance.DARK, DeviceMemory(settings).device[APPEARANCE])
    }

    @Test
    fun a_value_never_set_is_the_default() {
        assertEquals(Appearance.SYSTEM, memory.device[APPEARANCE])
        assertEquals(emptySet(), memory.database("a")[owners])
    }

    @Test
    fun a_value_that_cannot_be_read_is_the_default() {
        settings.putString("v2.device.appearance", "\"SEPIA\"")

        assertEquals(Appearance.SYSTEM, memory.device[APPEARANCE])
    }

    @Test
    fun what_is_kept_for_one_database_is_not_seen_by_another() {
        memory.database("/home/a.db")[owners] = setOf(1)

        assertEquals(emptySet(), memory.database("/home/b.db")[owners])
        assertEquals(emptySet(), memory.device[owners])
        assertEquals(setOf(1L), memory.database("/home/a.db")[owners])
    }

    @Test
    fun ids_that_no_longer_exist_are_left_out() {
        val database = memory.database("a")
        database[owners] = setOf(1, 2)

        assertEquals(setOf(2L), database.existing(owners, setOf(2, 3)))
        assertEquals(setOf(1L, 2L), database[owners])
    }

    @Test
    fun the_old_apps_values_are_not_read() {
        settings.putString("ui.appearance", "\"DARK\"")

        assertEquals(Appearance.SYSTEM, memory.device[APPEARANCE])
    }

    @Test
    fun a_device_is_called_as_the_computer_until_a_person_says_otherwise() {
        assertEquals("laptop", memory.deviceName("laptop"))

        memory.device[DEVICE_NAME] = "Study"

        assertEquals("Study", memory.deviceName("laptop"))
    }

    @Test
    fun an_installation_makes_its_value_once() {
        val first = memory.installation()

        assertTrue(first.length >= 32)
        assertEquals(first, DeviceMemory(settings).installation())
        assertNotEquals(first, DeviceMemory(InMemoryLocalSettings()).installation())
    }
}

package com.moneymanager.localsettings

import com.moneymanager.credentialvault.testing.InMemoryLocalSettings
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class UiStateStoreTest {
    @Serializable
    private data class Filter(
        val text: String,
        val ids: Set<Long>,
    )

    @Test
    fun `a stored value reads back`() {
        val store = UiStateStore(InMemoryLocalSettings())
        val filter = Filter("abc", setOf(1, 2))
        store.put("f", Filter.serializer(), filter)
        assertEquals(filter, store.get("f", Filter.serializer()))
    }

    @Test
    fun `a missing value is null`() {
        assertNull(UiStateStore(InMemoryLocalSettings()).get("x", String.serializer()))
    }

    @Test
    fun `a value that does not decode is null`() {
        val settings = InMemoryLocalSettings()
        settings.putString("ui.f", "not json")
        assertNull(UiStateStore(settings).get("f", Filter.serializer()))
    }

    @Test
    fun `stores with different prefixes do not read each others values`() {
        val settings = InMemoryLocalSettings()
        UiStateStore(settings).put("f", String.serializer(), "old")
        assertNull(UiStateStore(settings, "other.").get("f", String.serializer()))
    }
}

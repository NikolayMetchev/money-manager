package com.moneymanager.tools.strategycatalog

import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals

class StrataLocationTest {
    private val locations = strataCatalogueLocations()

    @Test
    fun `every Strata calendar is published`() {
        assertEquals(strataCalendarIds(), STRATA_LOCATIONS.map { it.id }.toSet())
    }

    @Test
    fun `London's holidays are gov_uk's England and Wales bank holidays`() {
        val london = locations.single { it.name == "London" }
        assertEquals(
            listOf(
                "2025-01-01",
                "2025-04-18",
                "2025-04-21",
                "2025-05-05",
                "2025-05-26",
                "2025-08-25",
                "2025-12-25",
                "2025-12-26",
            ),
            london.holidays.filter { it.startsWith("2025") },
        )
        assertEquals(listOf("SATURDAY", "SUNDAY"), london.weekendDays)
    }

    @Test
    fun `every location has a valid zone`() {
        for (location in locations) ZoneId.of(location.timeZone)
    }
}

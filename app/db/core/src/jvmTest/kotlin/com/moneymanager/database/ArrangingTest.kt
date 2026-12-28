package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.database.writer.write
import com.moneymanager.importer.registerConnection
import com.moneymanager.importer.removeConnection
import com.moneymanager.importer.removeHolidayCalendar
import com.moneymanager.importer.saveHolidayCalendar
import com.moneymanager.importer.saveImportStrategy
import com.moneymanager.importer.setLedgerDefaultLocation
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ArrangingTest {
    @Test
    fun `a location is removed unless it is the default or an account is there`() =
        runTest {
            withInMemoryLedger { database ->
                val london = database.saveHolidayCalendar("London", TimeZone.UTC, emptySet())
                val gulf = database.saveHolidayCalendar("Gulf", TimeZone.UTC, emptySet(), setOf(DayOfWeek.FRIDAY))
                assertEquals(
                    listOf(5L),
                    database.read.settingsQueries
                        .calendarWeekend(gulf)
                        .awaitAsList(),
                )
                database.setLedgerDefaultLocation(london)
                database.write.entitiesQueries.insertEntity("ACCOUNT", "Bank")
                val bank =
                    database.read.ledgerQueries
                        .lastId()
                        .awaitAsOne()
                database.write.entitiesQueries.insertAccount(bank)
                database.write.settingsQueries.setAccountLocation(bank, gulf)

                assertFailsWith<IllegalArgumentException> { database.removeHolidayCalendar(london) }
                val used = assertFailsWith<IllegalArgumentException> { database.removeHolidayCalendar(gulf) }
                assertTrue("Bank" in used.message.orEmpty())
                database.write.settingsQueries.clearAccountLocation(bank)
                database.removeHolidayCalendar(gulf)
                assertEquals(
                    listOf("London"),
                    database.read.settingsQueries
                        .holidayCalendars()
                        .awaitAsList()
                        .map { it.name },
                )
            }
        }

    @Test
    fun `a connection with downloads is only no longer offered and comes back by its name`() =
        runTest {
            withInMemoryLedger { database ->
                val strategy = database.saveImportStrategy("Bank", "{}")
                val connection = database.registerConnection("Alice", strategy)
                database.removeConnection(connection)
                assertEquals(
                    emptyList(),
                    database.read.strategiesQueries
                        .connections()
                        .awaitAsList(),
                )

                val again = database.registerConnection("Alice", strategy)
                database.write.strategiesQueries.hideConnection(again)
                assertEquals(
                    emptyList(),
                    database.read.queriesQueries
                        .connectionList()
                        .awaitAsList(),
                )
                assertEquals(again, database.registerConnection("alice", strategy))
                assertEquals(
                    1,
                    database.read.queriesQueries
                        .connectionList()
                        .awaitAsList()
                        .size,
                )
            }
        }
}

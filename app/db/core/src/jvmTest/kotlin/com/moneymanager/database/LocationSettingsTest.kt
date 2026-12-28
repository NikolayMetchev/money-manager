package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.moneymanager.database.sql.schema.MoneyManagerDatabase
import com.moneymanager.database.writer.write
import com.moneymanager.importer.completeSetup
import com.moneymanager.importer.saveHolidayCalendar
import com.moneymanager.importer.setLedgerDefaultCurrency
import com.moneymanager.importer.setLedgerDefaultLocation
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LocationSettingsTest {
    @Test
    fun `account locations and defaults refer to real calendars and settings renew the mark`() =
        runTest {
            JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { driver ->
                driver.execute(null, "PRAGMA foreign_keys = ON", 0)
                MoneyManagerDatabase.Schema.create(driver).await()
                val database = LedgerDatabase(driver)
                val ledger = database.read.ledgerQueries
                val original = ledger.mark().awaitAsOne()
                val christmas = LocalDate.parse("2026-12-25")
                val uk = database.saveHolidayCalendar("UK", TimeZoneContext.System.get("Europe/London"), setOf(christmas))
                val afterCalendar = ledger.mark().awaitAsOne()
                assertNotEquals(original, afterCalendar)
                assertEquals(uk, database.saveHolidayCalendar("UK", TimeZoneContext.System.get("Europe/London"), setOf(christmas)))
                assertEquals(afterCalendar, ledger.mark().awaitAsOne())
                assertEquals(
                    listOf(christmas.toString()),
                    database.read.settingsQueries
                        .calendarHolidays(uk)
                        .awaitAsList(),
                )
                val us = database.saveHolidayCalendar("US", TimeZoneContext.System.get("America/New_York"), emptySet())
                database.setLedgerDefaultLocation(uk)
                val entities = database.write.entitiesQueries
                entities.insertEntity("ACCOUNT", "Bank")
                val bank = ledger.lastId().awaitAsOne()
                entities.insertAccount(bank)
                assertNull(database.accountLocationsInForce()[bank])
                database.write.settingsQueries.setAccountLocation(bank, us)
                assertEquals(us, database.accountLocationsInForce()[bank])
                assertFails { database.write.settingsQueries.deleteCalendar(us) }
                database.write.settingsQueries.clearAccountLocation(bank)
                assertNull(database.accountLocationsInForce()[bank])
                assertFails { database.setLedgerDefaultLocation(999L) }

                entities.insertEntity("ASSET", "Pound")
                val pounds = ledger.lastId().awaitAsOne()
                database.write.assetsQueries.insertAsset(pounds, "GBP")
                database.setLedgerDefaultCurrency(pounds)
                assertEquals(
                    pounds,
                    database.read.settingsQueries
                        .defaultCurrency()
                        .awaitAsOne(),
                )
                database.completeSetup()
                assertTrue(
                    database.read.settingsQueries
                        .setupWizardCompleted()
                        .awaitAsOne(),
                )
                val hasViolation =
                    driver
                        .executeQuery(null, "PRAGMA foreign_key_check", { cursor ->
                            QueryResult.Value(cursor.next().value)
                        }, 0)
                        .value
                assertFalse(hasViolation)
                assertNoProblems(database.integrityProblems() + foreignKeyProblems(driver))
            }
        }
}

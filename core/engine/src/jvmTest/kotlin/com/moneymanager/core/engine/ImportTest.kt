package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.integrityProblems
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.model.AccountRecord
import com.moneymanager.core.model.AssetIdentifier
import com.moneymanager.core.model.AssetRecord
import com.moneymanager.core.model.EventTime
import com.moneymanager.core.model.Fact
import com.moneymanager.core.model.ImportBatch
import com.moneymanager.core.model.ImportLine
import com.moneymanager.core.model.ImportRecord
import com.moneymanager.core.model.LineAccount
import com.moneymanager.core.model.Place
import com.moneymanager.core.model.Reading
import com.moneymanager.core.model.SourceKey
import com.moneymanager.core.model.SourceRow
import com.moneymanager.core.model.Standing
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

class ImportTest {
    @Test
    fun `a failed write and a repeated request leave balances history and mark alone`() =
        runTest {
            val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
            try {
                driver.execute(null, "PRAGMA foreign_keys = ON", 0)
                MoneyManagerDatabase.Schema.create(driver).await()
                val database = MoneyManagerDatabase(driver)
                val queries = database.ledgerQueries
                val initial = queries.mark().awaitAsOne()
                val request =
                    ImportRequest(listOf(file("Account 40005678", "Marcus", "-25.00"), file("Marcus", "Account 40005678", "25.00")), TIME)

                // Abort after the first file has already written its source, rows and records.
                driver.execute(
                    null,
                    "CREATE TRIGGER fail_marcus BEFORE INSERT ON source_file WHEN NEW.name = 'Marcus.csv' " +
                        "BEGIN SELECT RAISE(ABORT, 'test failure'); END",
                    0,
                )
                assertFails { database.importFiles(request) }
                assertEquals(initial, queries.mark().awaitAsOne())
                assertTrue(queries.knownFiles().awaitAsList().isEmpty())
                assertTrue(queries.allLegs().awaitAsList().isEmpty())
                assertTrue(queries.changes().awaitAsList().isEmpty())

                driver.execute(null, "DROP TRIGGER fail_marcus", 0)
                assertTrue(database.importFiles(request))
                val mark = queries.mark().awaitAsOne()
                val legs = queries.allLegs().awaitAsList()
                val changes = queries.changes().awaitAsList()
                assertNotEquals(initial, mark)
                assertEquals(1, changes.size)
                val expected = mapOf("Marcus" to BigDecimal("25.00"), "Account 40005678" to BigDecimal("-25.00"))
                assertEquals(expected.keys, legs.map { it.account }.toSet())
                assertEquals(expected.size, legs.size)
                for (leg in legs) assertEquals(0, expected.getValue(leg.account).compareTo(BigDecimal(leg.amount)))
                assertEquals(2, queries.matchedRecords().awaitAsList().size)

                assertFalse(database.importFiles(request))
                assertEquals(mark, queries.mark().awaitAsOne())
                assertEquals(changes, queries.changes().awaitAsList())
                assertEquals(legs, queries.allLegs().awaitAsList())
                assertTrue(database.integrityProblems().isEmpty())
            } finally {
                driver.close()
            }
        }
}

private val TIME = Instant.parse("2026-12-01T00:00:00Z")

private fun file(
    account: String,
    counterparty: String,
    amountText: String,
): FileBatch {
    val row = SourceRow(0, 1)
    val asset = AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode("GBP"))))
    val amount = BigDecimal(amountText)

    fun line(
        standing: Standing,
        name: String,
        value: BigDecimal,
    ): ImportLine =
        ImportLine(
            standing,
            LineAccount.Reported(AccountRecord(listOf(Fact(name)), emptyList())),
            asset,
            value,
            setOf(row),
            listOf(Place.Cell(0, 1, 0)),
        )
    val record =
        ImportRecord(
            EventTime.DateOnly(LocalDate(2026, 12, 1)),
            "Transfer",
            lines = listOf(line(Standing.Own, account, amount), line(Standing.Claimed, counterparty, -amount)),
        )
    return FileBatch(
        "$account.csv",
        mapOf(row to listOf(amountText)),
        ImportBatch(SourceKey(account), producedAt = TIME, reading = Reading(account), records = listOf(record)),
    )
}

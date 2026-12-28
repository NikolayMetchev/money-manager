package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.moneymanager.database.sql.schema.MoneyManagerDatabase
import com.moneymanager.database.writer.write
import com.moneymanager.test.database.insertTestChange
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNull

class AssetsTest {
    @Test
    fun `assets keep source codes and prefer typed facts over newer sources`() =
        runTest {
            JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { driver ->
                driver.execute(null, "PRAGMA foreign_keys = ON", 0)
                MoneyManagerDatabase.Schema.create(driver).await()
                val database = LedgerDatabase(driver)
                val ledgerReads = database.read.ledgerQueries
                val ledgerWrites = database.write.ledgerQueries
                val entitiesReads = database.read.entitiesQueries
                val testEntitiesReads = database.testReads.entityReadsQueries
                val entitiesWrites = database.write.entitiesQueries
                val assetsReads = database.read.assetsQueries
                val testAssetsReads = database.testReads.entityReadsQueries
                val assetsWrites = database.write.assetsQueries

                entitiesWrites.insertEntity("ASSET", "Pound sterling")
                val pound = ledgerReads.lastId().awaitAsOne()
                assetsWrites.insertAsset(pound, "GBP")
                entitiesWrites.insertEntity("ACCOUNT", "Bank")
                val bank = ledgerReads.lastId().awaitAsOne()
                assertFails { assetsWrites.insertAsset(bank, "Bank") }
                entitiesWrites.insertAccount(bank)
                entitiesWrites.insertIdentifierType("ASSET", "Currency code", 0)
                val currency = ledgerReads.lastId().awaitAsOne()
                entitiesWrites.insertIdentifierType("ASSET", "Ticker", 1)
                val ticker = ledgerReads.lastId().awaitAsOne()

                suspend fun report(
                    date: String,
                    kind: String,
                    decimals: Long,
                    typed: Boolean,
                ): Long {
                    ledgerWrites.insertSource(date)
                    val source = ledgerReads.lastId().awaitAsOne()
                    entitiesWrites.insertEntityRecord(source, "ASSET")
                    val record = ledgerReads.lastId().awaitAsOne()
                    entitiesWrites.putRecordEntity(record, pound)
                    if (typed) entitiesWrites.insertTypedRecord(record, pound)
                    entitiesWrites.insertEntityFact(record)
                    assetsWrites.insertAssetKind(ledgerReads.lastId().awaitAsOne(), kind)
                    entitiesWrites.insertEntityFact(record)
                    assetsWrites.insertAssetDecimals(ledgerReads.lastId().awaitAsOne(), decimals)
                    entitiesWrites.insertEntityFact(record)
                    entitiesWrites.insertReportedIdentifier(ledgerReads.lastId().awaitAsOne(), currency, "GBP")
                    entitiesWrites.insertEntityFact(record)
                    entitiesWrites.insertReportedIdentifier(ledgerReads.lastId().awaitAsOne(), ticker, "POUND")
                    return source
                }

                val oldest = report("2026-12-01T00:00:00Z", "SECURITY", 3, false)
                val newer = report("2026-12-03T00:00:00Z", "CRYPTO", 8, false)
                assertEquals("CRYPTO", assetsReads.kindOf(pound).awaitAsOne())
                assertEquals(8L, testAssetsReads.decimalsOf(pound).awaitAsOne())
                val typed = report("2026-12-02T00:00:00Z", "CURRENCY", 2, true)
                assertEquals("CURRENCY", assetsReads.kindOf(pound).awaitAsOne())
                assertEquals(2L, testAssetsReads.decimalsOf(pound).awaitAsOne())
                assertEquals(pound, testEntitiesReads.findEntityIdentifier(currency, "GBP").awaitAsOne())
                assertEquals(
                    setOf("GBP", "POUND"),
                    entitiesReads
                        .identifiersOf(pound)
                        .awaitAsList()
                        .map { it.identifier_value }
                        .toSet(),
                )

                val change = database.insertTestChange("2026-12-04T00:00:00Z")
                val decisions = database.write.decisionsQueries
                decisions.insertDecision(change)
                val choose = ledgerReads.lastId().awaitAsOne()
                decisions.chooseAssetSymbol(choose, pound, ticker, "POUND")
                assertEquals("POUND", assetsReads.chosenSymbol(pound).awaitAsOne())
                decisions.withdrawDecision(choose, change)
                assertNull(assetsReads.chosenSymbol(pound).awaitAsOneOrNull())

                database.write.sourceLifecycleQueries.removeSource(typed, change)
                assertEquals("CRYPTO", assetsReads.kindOf(pound).awaitAsOne())
                database.write.sourceLifecycleQueries.removeSource(newer, change)
                assertEquals("SECURITY", assetsReads.kindOf(pound).awaitAsOne())
                database.write.sourceLifecycleQueries.removeSource(oldest, change)
                assertNull(assetsReads.kindOf(pound).awaitAsOneOrNull())
                assertNull(testAssetsReads.decimalsOf(pound).awaitAsOneOrNull())
                assertNoProblems(database.integrityProblems() + foreignKeyProblems(driver))
            }
        }
}

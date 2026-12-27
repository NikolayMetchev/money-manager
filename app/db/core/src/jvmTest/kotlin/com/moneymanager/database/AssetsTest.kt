package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.moneymanager.database.sql.MoneyManagerDatabase
import com.moneymanager.test.database.insertTestChange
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
                val database = MoneyManagerDatabase(driver)
                val ledger = database.ledgerQueries
                val entities = database.entitiesQueries
                val assets = database.assetsQueries

                entities.insertEntity("ASSET", "Pound sterling")
                val pound = ledger.lastId().awaitAsOne()
                assets.insertAsset(pound, "GBP")
                entities.insertEntity("ACCOUNT", "Bank")
                val bank = ledger.lastId().awaitAsOne()
                assertFails { assets.insertAsset(bank, "Bank") }
                entities.insertAccount(bank)
                entities.insertIdentifierType("ASSET", "Currency code", 0)
                val currency = ledger.lastId().awaitAsOne()
                entities.insertIdentifierType("ASSET", "Ticker", 1)
                val ticker = ledger.lastId().awaitAsOne()

                suspend fun report(
                    date: String,
                    kind: String,
                    decimals: Long,
                    typed: Boolean,
                ): Long {
                    ledger.insertSource(date)
                    val source = ledger.lastId().awaitAsOne()
                    entities.insertEntityRecord(source, "ASSET")
                    val record = ledger.lastId().awaitAsOne()
                    entities.putRecordEntity(record, pound)
                    if (typed) entities.insertTypedRecord(record, pound)
                    entities.insertEntityFact(record)
                    assets.insertAssetKind(ledger.lastId().awaitAsOne(), kind)
                    entities.insertEntityFact(record)
                    assets.insertAssetDecimals(ledger.lastId().awaitAsOne(), decimals)
                    entities.insertEntityFact(record)
                    entities.insertReportedIdentifier(ledger.lastId().awaitAsOne(), currency, "GBP")
                    entities.insertEntityFact(record)
                    entities.insertReportedIdentifier(ledger.lastId().awaitAsOne(), ticker, "POUND")
                    return source
                }

                val oldest = report("2026-12-01T00:00:00Z", "SECURITY", 3, false)
                val newer = report("2026-12-03T00:00:00Z", "CRYPTO", 8, false)
                assertEquals("CRYPTO", assets.kindOf(pound).awaitAsOne())
                assertEquals(8L, assets.decimalsOf(pound).awaitAsOne())
                val typed = report("2026-12-02T00:00:00Z", "CURRENCY", 2, true)
                assertEquals("CURRENCY", assets.kindOf(pound).awaitAsOne())
                assertEquals(2L, assets.decimalsOf(pound).awaitAsOne())
                assertEquals(pound, entities.findEntityIdentifier(currency, "GBP").awaitAsOne())
                assertEquals(
                    setOf("GBP", "POUND"),
                    entities
                        .identifiersOf(pound)
                        .awaitAsList()
                        .map { it.identifier_value }
                        .toSet(),
                )

                val change = database.insertTestChange("2026-12-04T00:00:00Z")
                val decisions = database.decisionsQueries
                decisions.insertDecision(change)
                val choose = ledger.lastId().awaitAsOne()
                decisions.chooseAssetSymbol(choose, pound, ticker, "POUND")
                assertEquals("POUND", assets.chosenSymbol(pound).awaitAsOne())
                decisions.withdrawDecision(choose, change)
                assertNull(assets.chosenSymbol(pound).awaitAsOneOrNull())

                database.sourceLifecycleQueries.removeSource(typed, change)
                assertEquals("CRYPTO", assets.kindOf(pound).awaitAsOne())
                database.sourceLifecycleQueries.removeSource(newer, change)
                assertEquals("SECURITY", assets.kindOf(pound).awaitAsOne())
                database.sourceLifecycleQueries.removeSource(oldest, change)
                assertNull(assets.kindOf(pound).awaitAsOneOrNull())
                assertNull(assets.decimalsOf(pound).awaitAsOneOrNull())
                assertNoProblems(database.integrityProblems() + foreignKeyProblems(driver))
            }
        }
}

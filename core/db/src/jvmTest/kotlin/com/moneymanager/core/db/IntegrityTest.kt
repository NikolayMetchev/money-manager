package com.moneymanager.core.db

import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.test.core.db.insertTestChange
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertTrue

class IntegrityTest {
    @Test
    fun `the assembled schema has no invalid foreign keys or logical violations when empty`() =
        runTest {
            withCheckedInMemoryLedger { database ->
                assertNoProblems(database.integrityProblems())
            }
        }

    @Test
    fun `the audit diagnoses incomplete content and unbalanced transactions`() =
        runTest {
            JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { driver ->
                driver.execute(null, "PRAGMA foreign_keys = ON", 0)
                MoneyManagerDatabase.Schema.create(driver).await()
                val database = MoneyManagerDatabase(driver)
                val ledger = database.ledgerQueries
                ledger.insertSource("2026-12-01T00:00:00Z")
                val source = ledger.lastId().awaitAsOne()
                ledger.insertFile(source, "broken.csv", "broken")
                ledger.insertTransaction("2026-12-01", 0, 1, "")
                val transaction = ledger.lastId().awaitAsOne()
                ledger.insertLeg(transaction, "Bank", "GBP", "-10", "2026-12-01", 0, 1)
                ledger.insertLeg(transaction, "Shop", "GBP", "9", "2026-12-01", 0, 1)
                val failures = database.integrityProblems()
                assertTrue(failures.any { "File has no preserved content" in it })
                assertTrue(failures.any { "does not balance" in it })
                assertTrue(failures.any { "No change made the transaction" in it })
                database.filesQueries.insertBlob(source, byteArrayOf(1))
                ledger.insertLeg(transaction, "Fees", "GBP", "1", "2026-12-01", 0, 1)
                database.decisionsQueries.saveTransactionMade(transaction, database.insertTestChange("2026-12-01T00:00:00Z"))
                assertNoProblems(database.integrityProblems() + foreignKeyProblems(driver))
                database.suggestionsQueries.insertSuggestion("ONE_EVENT")
                assertTrue(database.integrityProblems().any { "Suggestion has the wrong parts" in it })
            }
        }

    @Test
    fun `a fee account set or taken away without its history is a problem`() =
        runTest {
            withInMemoryLedger { database ->
                val entities = database.entitiesQueries
                val [bank, fees] =
                    listOf("Bank", "Bank Fees").map { name ->
                        entities.insertEntity("ACCOUNT", name)
                        database.ledgerQueries
                            .lastId()
                            .awaitAsOne()
                            .also { entities.insertAccount(it) }
                    }
                val problem = "Account $bank has a fee account that does not match its history"
                entities.insertFeeAccountLink(bank, fees)
                assertTrue(problem in database.integrityProblems())
                val change = database.insertTestChange("2026-12-01T00:00:00Z")
                entities.addEntityHistory(change, bank, "ADDED", "FEE_ACCOUNT", "Fee account", fees.toString())
                assertNoProblems(database.integrityProblems())
                entities.deleteFeeAccountLink(bank)
                assertTrue(problem in database.integrityProblems())
            }
        }
}

package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.moneymanager.database.sql.schema.MoneyManagerDatabase
import com.moneymanager.database.writer.write
import com.moneymanager.test.database.insertTestChange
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
                val database = LedgerDatabase(driver)
                val ledgerReads = database.read.ledgerQueries
                val ledgerWrites = database.write.ledgerQueries
                ledgerWrites.insertSource("2026-12-01T00:00:00Z")
                val source = ledgerReads.lastId().awaitAsOne()
                ledgerWrites.insertFile(source, "broken.csv", "broken")
                ledgerWrites.insertTransaction("2026-12-01", 0, 1, "")
                val transaction = ledgerReads.lastId().awaitAsOne()
                ledgerWrites.insertLeg(transaction, "Bank", "GBP", "-10", "2026-12-01", 0, 1)
                ledgerWrites.insertLeg(transaction, "Shop", "GBP", "9", "2026-12-01", 0, 1)
                val failures = database.integrityProblems()
                assertTrue(failures.any { "File has no preserved content" in it })
                assertTrue(failures.any { "does not balance" in it })
                assertTrue(failures.any { "No change made the transaction" in it })
                database.write.filesQueries.insertBlob(source, byteArrayOf(1))
                ledgerWrites.insertLeg(transaction, "Fees", "GBP", "1", "2026-12-01", 0, 1)
                database.write.decisionsQueries.saveTransactionMade(transaction, database.insertTestChange("2026-12-01T00:00:00Z"))
                assertNoProblems(database.integrityProblems() + foreignKeyProblems(driver))
                database.write.suggestionsQueries.insertSuggestion("ONE_EVENT")
                assertTrue(database.integrityProblems().any { "Suggestion has the wrong parts" in it })
            }
        }

    @Test
    fun `a fee account set or taken away without its history is a problem`() =
        runTest {
            withInMemoryLedger { database ->
                val entities = database.write.entitiesQueries
                val [bank, fees] =
                    listOf("Bank", "Bank Fees").map { name ->
                        entities.insertEntity("ACCOUNT", name)
                        database.read.ledgerQueries
                            .lastId()
                            .awaitAsOne()
                            .also { entities.insertAccount(it) }
                    }
                val problem = "A fee account does not match its history: $bank"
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

package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.moneymanager.database.sql.schema.MoneyManagerDatabase
import com.moneymanager.database.writer.write
import com.moneymanager.test.database.insertTestChange
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class IntegrityTest {
    @Test
    fun `each line with the wrong number of stated figures is reported once`() =
        runTest {
            JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { driver ->
                MoneyManagerDatabase.Schema.create(driver).await()
                // Simulate damage to data that would be rejected during an ordinary import.
                driver.execute(null, "DROP TRIGGER stated_balance_standing", 0)
                driver.execute(null, "DROP TRIGGER stated_worth_standing", 0)
                driver.execute(null, "DROP TRIGGER stated_total_standing", 0)
                val database = LedgerDatabase(driver)
                val ledger = database.write.ledgerQueries
                val figures = database.write.reconciliationQueries
                val reads = database.read.ledgerQueries
                ledger.insertSource("2026-12-01T00:00:00Z")
                val source = reads.lastId().awaitAsOne()
                ledger.insertRecord(source, "2026-12-01", "")
                val record = reads.lastId().awaitAsOne()
                val expected = mutableListOf<Long>()
                for (standing in listOf("OWN", "STATED")) {
                    for (count in 0..3) {
                        val position = count.toLong() + if (standing == "OWN") 0L else 4L
                        ledger.insertLine(record, source, position, standing, "Bank", "GBP", "1")
                        val line = reads.lastId().awaitAsOne()
                        if (count >= 1) figures.saveStatedBalance(line, 0)
                        if (count >= 2) figures.saveStatedWorth(line, 0)
                        if (count >= 3) figures.saveStatedTotal(line, "Bank", "Gross", 0, 0)
                        if (count != if (standing == "STATED") 1 else 0) expected.add(line)
                    }
                }
                val found = database.integrityFindings().filter { it.kind == "Stated-line standing and figure type disagree" }
                assertEquals(
                    expected.map { IntegrityProblem("Stated-line standing and figure type disagree", ProblemAbout.LINE, it) },
                    found,
                )
            }
        }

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
    fun `an exchange of an asset that its record calls by an older name balances`() =
        runTest {
            withInMemoryLedger { database ->
                val entities = database.write.entitiesQueries
                val ledger = database.write.ledgerQueries
                val reads = database.read.ledgerQueries
                val [renamed, coin] =
                    listOf("NEW", "BNB").map { symbol ->
                        entities.insertEntity("ASSET", symbol)
                        reads
                            .lastId()
                            .awaitAsOne()
                            .also { database.write.assetsQueries.insertAsset(it, symbol) }
                    }
                ledger.insertSource("2026-12-01T00:00:00Z")
                val source = reads.lastId().awaitAsOne()
                ledger.insertRecord(source, "2026-12-01", "")
                val record = reads.lastId().awaitAsOne()
                ledger.insertTransaction("2026-12-01", 0, 1, "")
                val transaction = reads.lastId().awaitAsOne()
                ledger.matchRecord(record, transaction)
                // The record gives the old name, and the leg the one the asset has now.
                listOf(Triple("OLD", "NEW", renamed) to "-2", Triple("BNB", "BNB", coin) to "1").forEachIndexed {
                    position,
                    [names, amount],
                    ->
                    val [said, shown, asset] = names
                    ledger.insertLine(record, source, position.toLong(), "OWN", "Exchange", said, amount)
                    val line = reads.lastId().awaitAsOne()
                    ledger.markLineExchanged(line)
                    database.write.assetsQueries.saveLineAsset(line, asset)
                    ledger.insertLeg(transaction, "Exchange", shown, amount, "2026-12-01", 0, 1)
                    database.write.assetsQueries.saveLegAsset(reads.lastId().awaitAsOne(), asset)
                }
                val problems = database.integrityProblems()
                assertTrue(problems.none { "does not balance" in it || "it says it exchanged" in it }, problems.toString())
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

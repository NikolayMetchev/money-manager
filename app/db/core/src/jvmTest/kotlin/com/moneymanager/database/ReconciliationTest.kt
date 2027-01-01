package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.database.writer.write
import com.moneymanager.test.database.insertTestChange
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertTrue

class ReconciliationTest {
    @Test
    fun `stated lines remain evidence without making movements and comparison links retain their scope`() =
        runTest {
            withCheckedInMemoryLedger { database ->
                val ledgerReads = database.read.ledgerQueries
                val ledgerWrites = database.write.ledgerQueries
                val reconciliationReads = database.read.reconciliationQueries
                val testReconciliationReads = database.testReads.decisionReadsQueries
                val reconciliationWrites = database.write.reconciliationQueries
                ledgerWrites.insertSource("2026-12-01T00:00:00Z")
                val source = ledgerReads.lastId().awaitAsOne()
                ledgerWrites.insertFile(source, "statement.csv", "statement")
                database.write.filesQueries.insertBlob(source, byteArrayOf(1))
                database.write.filesQueries.insertSheet(source, 0, "Statement")
                ledgerWrites.insertRow(source, 0, 1)
                ledgerWrites.insertRecord(source, "2026-12-01", "Balance")
                val record = ledgerReads.lastId().awaitAsOne()
                ledgerWrites.insertLine(record, source, 0, "STATED", "Bank", "GBP", "640")
                val balance = ledgerReads.lastId().awaitAsOne()
                ledgerWrites.linkRow(balance, source, 0, 1)
                reconciliationWrites.saveStatedBalance(balance, 1)
                assertFails { reconciliationWrites.saveStatedWorth(balance, 1) }
                reconciliationWrites.saveAllBalances(record)
                assertEquals("640", testReconciliationReads.statedBalances("Bank").awaitAsOne().amount)
                assertEquals(record, reconciliationReads.allBalancesRecords().awaitAsOne())

                ledgerWrites.insertLine(record, source, 1, "STATED", "Bank", "GBP", "4120")
                val total = ledgerReads.lastId().awaitAsOne()
                ledgerWrites.linkRow(total, source, 0, 1)
                reconciliationWrites.saveStatedTotal(total, "Acme #42", "Income tax", 1, 10)
                assertEquals("4120", testReconciliationReads.totalAmountsForFigure("Acme #42", "Income tax").awaitAsOne().amount)
                ledgerWrites.insertTransaction("2026-12-01", 0, 1, "")
                val transaction = ledgerReads.lastId().awaitAsOne()
                ledgerWrites.insertLeg(transaction, "Bank", "GBP", "640", "2026-12-01", 0, 1)
                val leg = ledgerReads.lastId().awaitAsOne()
                assertFails { ledgerWrites.matchLine(balance, leg) }
                ledgerWrites.deleteTransaction(transaction)
                assertTrue(ledgerReads.recordsForMatching(emptyList(), emptyList(), 0, emptyList()).awaitAsList().isEmpty())

                reconciliationWrites.insertComparison("Koinly")
                val comparison = reconciliationReads.comparisonId("Koinly").awaitAsOne()
                reconciliationWrites.linkComparisonSource(source, comparison)
                reconciliationWrites.addComparisonAccount(comparison, "Wallet")
                val wallet = reconciliationReads.comparisonAccountId(comparison, "Wallet").awaitAsOne()
                reconciliationWrites.linkComparisonLine(balance, wallet)
                val entities = database.write.entitiesQueries
                entities.insertEntity("ACCOUNT", "Bank")
                val bank = ledgerReads.lastId().awaitAsOne()
                entities.insertAccount(bank)
                val change = database.insertTestChange("2026-12-02T00:00:00Z")
                val decisions = database.write.decisionsQueries
                decisions.insertDecision(change)
                reconciliationWrites.linkComparisonAccount(ledgerReads.lastId().awaitAsOne(), wallet, bank)
                assertEquals(bank, testReconciliationReads.linkedAccounts(wallet).awaitAsOne())
                decisions.insertDecision(change)
                val rejection = ledgerReads.lastId().awaitAsOne()
                reconciliationWrites.rejectComparisonAccount(rejection, wallet)
                assertTrue(testReconciliationReads.linkedAccounts(wallet).awaitAsList().isEmpty())
                decisions.withdrawDecision(rejection, change)
                assertEquals(bank, testReconciliationReads.linkedAccounts(wallet).awaitAsOne())
                assertNoProblems(database.integrityProblems())
            }
        }

    @Test
    fun `a gap opens again when its answer source is removed`() =
        runTest {
            withCheckedInMemoryLedger { database ->
                val ledgerReads = database.read.ledgerQueries
                val ledgerWrites = database.write.ledgerQueries
                val reconciliationReads = database.read.reconciliationQueries
                val reconciliationWrites = database.write.reconciliationQueries
                ledgerWrites.insertSource("2026-12-01T00:00:00Z")
                val source = ledgerReads.lastId().awaitAsOne()
                ledgerWrites.insertRecord(source, "2026-12-01", "Withdrawal")
                val record = ledgerReads.lastId().awaitAsOne()
                reconciliationWrites.insertGap(record, "Withdrawal fee", "PART")
                assertEquals(record, reconciliationReads.openGaps().awaitAsOne().record_id)
                ledgerWrites.insertSource("2026-12-02T00:00:00Z")
                val answerSource = ledgerReads.lastId().awaitAsOne()
                ledgerWrites.insertRecord(answerSource, "2026-12-01", "Fee")
                val answer = ledgerReads.lastId().awaitAsOne()
                val change = database.insertTestChange("2026-12-03T00:00:00Z")
                database.write.decisionsQueries.insertDecision(change)
                val decision = ledgerReads.lastId().awaitAsOne()
                database.write.decisionsQueries.insertRecordTarget(decision, record)
                reconciliationWrites.answerGap(decision, "Withdrawal fee", answer)
                assertTrue(reconciliationReads.openGaps().awaitAsList().isEmpty())
                database.write.sourceLifecycleQueries.removeSource(answerSource, change)
                assertEquals(record, reconciliationReads.openGaps().awaitAsOne().record_id)
                database.write.sourceLifecycleQueries.restoreSource(answerSource)
                assertTrue(reconciliationReads.openGaps().awaitAsList().isEmpty())
                assertNoProblems(database.integrityProblems())
            }
        }
}

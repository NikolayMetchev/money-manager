package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.test.database.insertTestChange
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
                val ledger = database.ledgerQueries
                val reconciliation = database.reconciliationQueries
                ledger.insertSource("2026-12-01T00:00:00Z")
                val source = ledger.lastId().awaitAsOne()
                ledger.insertFile(source, "statement.csv", "statement")
                database.filesQueries.insertBlob(source, byteArrayOf(1))
                database.filesQueries.insertSheet(source, 0, "Statement")
                ledger.insertRow(source, 0, 1)
                ledger.insertRecord(source, "2026-12-01", "Balance")
                val record = ledger.lastId().awaitAsOne()
                ledger.insertLine(record, source, 0, "STATED", "Bank", "GBP", "640")
                val balance = ledger.lastId().awaitAsOne()
                ledger.linkRow(balance, source, 0, 1)
                reconciliation.saveStatedBalance(balance, 1)
                assertFails { reconciliation.saveStatedWorth(balance, 1) }
                reconciliation.saveAllBalances(record)
                assertEquals("640", reconciliation.statedBalances("Bank").awaitAsOne().amount)
                assertEquals(record, reconciliation.allBalancesRecords().awaitAsOne())

                ledger.insertLine(record, source, 1, "STATED", "Bank", "GBP", "4120")
                val total = ledger.lastId().awaitAsOne()
                ledger.linkRow(total, source, 0, 1)
                reconciliation.saveStatedTotal(total, "Acme #42", "Income tax", 1, 10)
                assertEquals("4120", reconciliation.totalAmountsForFigure("Acme #42", "Income tax").awaitAsOne().amount)
                ledger.insertTransaction("2026-12-01", 0, 1, "")
                val transaction = ledger.lastId().awaitAsOne()
                ledger.insertLeg(transaction, "Bank", "GBP", "640", "2026-12-01", 0, 1)
                val leg = ledger.lastId().awaitAsOne()
                assertFails { ledger.matchLine(balance, leg) }
                ledger.deleteTransaction(transaction)
                assertTrue(ledger.recordsForMatching(emptyList(), emptyList()).awaitAsList().isEmpty())

                reconciliation.insertComparison("Koinly")
                val comparison = reconciliation.comparisonId("Koinly").awaitAsOne()
                reconciliation.linkComparisonSource(source, comparison)
                reconciliation.addComparisonAccount(comparison, "Wallet")
                val wallet = reconciliation.comparisonAccountId(comparison, "Wallet").awaitAsOne()
                reconciliation.linkComparisonLine(balance, wallet)
                val entities = database.entitiesQueries
                entities.insertEntity("ACCOUNT", "Bank")
                val bank = ledger.lastId().awaitAsOne()
                entities.insertAccount(bank)
                val change = database.insertTestChange("2026-12-02T00:00:00Z")
                val decisions = database.decisionsQueries
                decisions.insertDecision(change)
                reconciliation.linkComparisonAccount(ledger.lastId().awaitAsOne(), wallet, bank)
                assertEquals(bank, reconciliation.linkedAccounts(wallet).awaitAsOne())
                decisions.insertDecision(change)
                val rejection = ledger.lastId().awaitAsOne()
                reconciliation.rejectComparisonAccount(rejection, wallet)
                assertTrue(reconciliation.linkedAccounts(wallet).awaitAsList().isEmpty())
                decisions.withdrawDecision(rejection, change)
                assertEquals(bank, reconciliation.linkedAccounts(wallet).awaitAsOne())
                assertNoProblems(database.integrityProblems())
            }
        }

    @Test
    fun `a gap opens again when its answer source is removed`() =
        runTest {
            withCheckedInMemoryLedger { database ->
                val ledger = database.ledgerQueries
                val reconciliation = database.reconciliationQueries
                ledger.insertSource("2026-12-01T00:00:00Z")
                val source = ledger.lastId().awaitAsOne()
                ledger.insertRecord(source, "2026-12-01", "Withdrawal")
                val record = ledger.lastId().awaitAsOne()
                reconciliation.insertGap(record, "Withdrawal fee", "PART")
                assertEquals(record, reconciliation.openGaps().awaitAsOne().record_id)
                ledger.insertSource("2026-12-02T00:00:00Z")
                val answerSource = ledger.lastId().awaitAsOne()
                ledger.insertRecord(answerSource, "2026-12-01", "Fee")
                val answer = ledger.lastId().awaitAsOne()
                val change = database.insertTestChange("2026-12-03T00:00:00Z")
                database.decisionsQueries.insertDecision(change)
                val decision = ledger.lastId().awaitAsOne()
                database.decisionsQueries.insertRecordTarget(decision, record)
                reconciliation.answerGap(decision, "Withdrawal fee", answer)
                assertTrue(reconciliation.openGaps().awaitAsList().isEmpty())
                database.sourceLifecycleQueries.removeSource(answerSource, change)
                assertEquals(record, reconciliation.openGaps().awaitAsOne().record_id)
                database.sourceLifecycleQueries.restoreSource(answerSource)
                assertTrue(reconciliation.openGaps().awaitAsList().isEmpty())
                assertNoProblems(database.integrityProblems())
            }
        }
}

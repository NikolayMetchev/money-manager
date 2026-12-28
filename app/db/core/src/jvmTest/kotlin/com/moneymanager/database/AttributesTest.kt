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

class AttributesTest {
    @Test
    fun `attributes follow newest records and latest decisions with withdrawal`() =
        runTest {
            withCheckedInMemoryLedger { database ->
                val ledgerReads = database.read.ledgerQueries
                val ledgerWrites = database.write.ledgerQueries
                val attributesReads = database.read.attributesQueries
                val attributesWrites = database.write.attributesQueries
                val decisions = database.write.decisionsQueries
                attributesWrites.insertAttributeName("Bank's category")
                attributesWrites.insertAttributeName("BANK'S CATEGORY")
                val name = attributesReads.attributeNameId("Bank's category").awaitAsOne()
                ledgerWrites.insertTransaction("2026-12-01", 0, 1, "")
                val transaction = ledgerReads.lastId().awaitAsOne()
                val made = database.insertTestChange("2026-12-01T00:00:00Z")
                database.write.decisionsQueries.saveTransactionMade(transaction, made)
                ledgerWrites.insertLeg(transaction, "Bank", "GBP", "-10", "2026-12-01", 0, 1)
                ledgerWrites.insertLeg(transaction, "Shop", "GBP", "10", "2026-12-01", 0, 1)

                suspend fun report(
                    date: String,
                    value: String,
                ): Long {
                    ledgerWrites.insertSource(date)
                    val source = ledgerReads.lastId().awaitAsOne()
                    ledgerWrites.insertRecord(source, "2026-12-01", "Shopping")
                    val record = ledgerReads.lastId().awaitAsOne()
                    ledgerWrites.matchRecord(record, transaction)
                    attributesWrites.saveRecordAttribute(record, name, value)
                    return record
                }
                val old = report("2026-12-01T00:00:00Z", "Groceries")
                val recent = report("2026-12-02T00:00:00Z", "Shopping")
                assertEquals("Shopping", attributesReads.transactionAttributes(transaction).awaitAsOne().value_)
                val change = database.insertTestChange("2026-12-03T00:00:00Z")
                decisions.insertDecision(change)
                val first = ledgerReads.lastId().awaitAsOne()
                decisions.insertRecordTarget(first, old)
                attributesWrites.setAttributeDecision(first, name, "Gifts")
                decisions.insertDecision(change)
                val second = ledgerReads.lastId().awaitAsOne()
                decisions.insertRecordTarget(second, recent)
                attributesWrites.setAttributeDecision(second, name, "Travel")
                assertEquals("Travel", attributesReads.transactionAttributes(transaction).awaitAsOne().value_)
                decisions.insertDecision(change)
                val removal = ledgerReads.lastId().awaitAsOne()
                decisions.insertRecordTarget(removal, old)
                attributesWrites.removeAttributeDecision(removal, name)
                assertTrue(attributesReads.transactionAttributes(transaction).awaitAsList().isEmpty())
                decisions.withdrawDecision(removal, change)
                assertEquals("Travel", attributesReads.transactionAttributes(transaction).awaitAsOne().value_)
                decisions.withdrawDecision(second, change)
                assertEquals("Gifts", attributesReads.transactionAttributes(transaction).awaitAsOne().value_)
                decisions.withdrawDecision(first, change)
                assertEquals("Shopping", attributesReads.transactionAttributes(transaction).awaitAsOne().value_)
                assertEquals("Groceries", attributesReads.attributesForRecord(old).awaitAsOne().value_)
                assertNoProblems(database.integrityProblems())
            }
        }

    @Test
    fun `a line and its own part cannot count toward the same figure`() =
        runTest {
            withCheckedInMemoryLedger { database ->
                val ledgerReads = database.read.ledgerQueries
                val ledgerWrites = database.write.ledgerQueries
                val testAttributesReads = database.testReads.entityReadsQueries
                val attributesWrites = database.write.attributesQueries
                ledgerWrites.insertSource("2026-12-01T00:00:00Z")
                val source = ledgerReads.lastId().awaitAsOne()
                ledgerWrites.insertFile(source, "payslip.pdf", "payslip")
                database.write.filesQueries.insertBlob(source, byteArrayOf(1))
                database.write.filesQueries.insertSheet(source, 0, "Payslip")
                ledgerWrites.insertRow(source, 0, 1)
                ledgerWrites.insertRecord(source, "2026-12-01", "Gross pay")
                val record = ledgerReads.lastId().awaitAsOne()
                ledgerWrites.insertLine(record, source, 0, "OWN", "Payroll", "GBP", "600")
                val line = ledgerReads.lastId().awaitAsOne()
                ledgerWrites.linkRow(line, source, 0, 1)
                attributesWrites.saveSubLine(line, 0, "Income tax", "400000000000000000000")
                val tax = ledgerReads.lastId().awaitAsOne()
                attributesWrites.saveSubLine(line, 1, "National Insurance", "200000000000000000000")
                val insurance = ledgerReads.lastId().awaitAsOne()
                attributesWrites.saveLineFigure(line, "Acme #42", "Deductions")
                assertFails { attributesWrites.saveSubLineFigure(tax, "Acme #42", "Deductions") }
                attributesWrites.saveSubLineFigure(tax, "Acme #42", "Income tax")
                attributesWrites.saveSubLineFigure(insurance, "Acme #42", "National Insurance")
                assertEquals(line, testAttributesReads.linesForFigure("Acme #42", "Deductions").awaitAsOne().id)
                assertEquals(tax, testAttributesReads.subLinesForFigure("Acme #42", "Income tax").awaitAsOne().id)
                assertNoProblems(database.integrityProblems())
            }
        }
}

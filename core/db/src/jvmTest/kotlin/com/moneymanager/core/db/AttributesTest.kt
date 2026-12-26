package com.moneymanager.core.db

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.test.core.db.insertTestChange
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
                val ledger = database.ledgerQueries
                val attributes = database.attributesQueries
                val decisions = database.decisionsQueries
                attributes.insertAttributeName("Bank's category")
                attributes.insertAttributeName("BANK'S CATEGORY")
                val name = attributes.attributeNameId("Bank's category").awaitAsOne()
                ledger.insertTransaction("2026-12-01", 0, 1, "")
                val transaction = ledger.lastId().awaitAsOne()
                val made = database.insertTestChange("2026-12-01T00:00:00Z")
                database.decisionsQueries.saveTransactionMade(transaction, made)
                ledger.insertLeg(transaction, "Bank", "GBP", "-10", "2026-12-01", 0, 1)
                ledger.insertLeg(transaction, "Shop", "GBP", "10", "2026-12-01", 0, 1)

                suspend fun report(
                    date: String,
                    value: String,
                ): Long {
                    ledger.insertSource(date)
                    val source = ledger.lastId().awaitAsOne()
                    ledger.insertRecord(source, "2026-12-01", "Shopping")
                    val record = ledger.lastId().awaitAsOne()
                    ledger.matchRecord(record, transaction)
                    attributes.saveRecordAttribute(record, name, value)
                    return record
                }
                val old = report("2026-12-01T00:00:00Z", "Groceries")
                val recent = report("2026-12-02T00:00:00Z", "Shopping")
                assertEquals("Shopping", attributes.transactionAttributes(transaction).awaitAsOne().attribute_value)
                val change = database.insertTestChange("2026-12-03T00:00:00Z")
                decisions.insertDecision(change)
                val first = ledger.lastId().awaitAsOne()
                decisions.insertRecordTarget(first, old)
                attributes.setAttributeDecision(first, name, "Gifts")
                decisions.insertDecision(change)
                val second = ledger.lastId().awaitAsOne()
                decisions.insertRecordTarget(second, recent)
                attributes.setAttributeDecision(second, name, "Travel")
                assertEquals("Travel", attributes.transactionAttributes(transaction).awaitAsOne().attribute_value)
                decisions.insertDecision(change)
                val removal = ledger.lastId().awaitAsOne()
                decisions.insertRecordTarget(removal, old)
                attributes.removeAttributeDecision(removal, name)
                assertTrue(attributes.transactionAttributes(transaction).awaitAsList().isEmpty())
                decisions.withdrawDecision(removal, change)
                assertEquals("Travel", attributes.transactionAttributes(transaction).awaitAsOne().attribute_value)
                decisions.withdrawDecision(second, change)
                assertEquals("Gifts", attributes.transactionAttributes(transaction).awaitAsOne().attribute_value)
                decisions.withdrawDecision(first, change)
                assertEquals("Shopping", attributes.transactionAttributes(transaction).awaitAsOne().attribute_value)
                assertEquals("Groceries", attributes.attributesForRecord(old).awaitAsOne().value_)
                assertNoProblems(database.integrityProblems())
            }
        }

    @Test
    fun `a line and its own part cannot count toward the same figure`() =
        runTest {
            withCheckedInMemoryLedger { database ->
                val ledger = database.ledgerQueries
                val attributes = database.attributesQueries
                ledger.insertSource("2026-12-01T00:00:00Z")
                val source = ledger.lastId().awaitAsOne()
                ledger.insertFile(source, "payslip.pdf", "payslip")
                database.filesQueries.insertBlob(source, byteArrayOf(1))
                database.filesQueries.insertSheet(source, 0, "Payslip")
                ledger.insertRow(source, 0, 1)
                ledger.insertRecord(source, "2026-12-01", "Gross pay")
                val record = ledger.lastId().awaitAsOne()
                ledger.insertLine(record, source, 0, "OWN", "Payroll", "GBP", "600")
                val line = ledger.lastId().awaitAsOne()
                ledger.linkRow(line, source, 0, 1)
                attributes.saveSubLine(line, 0, "Income tax", "400000000000000000000")
                val tax = ledger.lastId().awaitAsOne()
                attributes.saveSubLine(line, 1, "National Insurance", "200000000000000000000")
                val insurance = ledger.lastId().awaitAsOne()
                attributes.saveLineFigure(line, "Acme #42", "Deductions")
                assertFails { attributes.saveSubLineFigure(tax, "Acme #42", "Deductions") }
                attributes.saveSubLineFigure(tax, "Acme #42", "Income tax")
                attributes.saveSubLineFigure(insurance, "Acme #42", "National Insurance")
                assertEquals(line, attributes.linesForFigure("Acme #42", "Deductions").awaitAsOne().id)
                assertEquals(tax, attributes.subLinesForFigure("Acme #42", "Income tax").awaitAsOne().id)
                assertNoProblems(database.integrityProblems())
            }
        }
}

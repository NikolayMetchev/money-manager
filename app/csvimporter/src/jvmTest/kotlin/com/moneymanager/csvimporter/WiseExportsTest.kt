package com.moneymanager.csvimporter

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.csvimporter.WiseFixtures.AT
import com.moneymanager.csvimporter.WiseFixtures.STATEMENT_COLUMNS
import com.moneymanager.csvimporter.WiseFixtures.account
import com.moneymanager.csvimporter.WiseFixtures.accounts
import com.moneymanager.csvimporter.WiseFixtures.balances
import com.moneymanager.csvimporter.WiseFixtures.history
import com.moneymanager.csvimporter.WiseFixtures.historyRow
import com.moneymanager.csvimporter.WiseFixtures.identifiers
import com.moneymanager.csvimporter.WiseFixtures.import
import com.moneymanager.csvimporter.WiseFixtures.statement
import com.moneymanager.csvimporter.WiseFixtures.statementRow
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importengineapi.SourceChange
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.createEntity
import com.moneymanager.importer.mergeEntity
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.time.Duration.Companion.days

/** Wise's two exports of one account, its transaction history and its balance statement, told in either order. */
class WiseExportsTest {
    private val later = AT + 1.days

    // 22.10 on a card, a 100.00 cash withdrawal with 5.95 of fees, and the monthly assets fee.
    private val historyRows =
        listOf(
            historyRow("CARD_TRANSACTION-3695047474"),
            historyRow(
                "CARD_TRANSACTION-3657285501",
                createdOn = "2026-04-10 16:47:18",
                sourceAmount = "100.00",
                sourceFee = "5.95",
                targetName = "Cash Machine",
                targetAmount = "105.95",
            ),
            historyRow(
                "ACCRUAL_CHARGE-16382514",
                createdOn = "2026-04-02 14:38:30",
                sourceAmount = "0.28",
                sourceFee = "",
                targetName = "TransferWise",
                targetAmount = "0.28",
                reference = "Assets fee 16382514",
            ),
        )

    private val statementRows =
        listOf(
            card("CARD-3695047474", "20-04-2026 12:39:52.429", "-22.1", "431.74", "Harbour Cafe Sur"),
            card("CARD-3657285501", "10-04-2026 17:47:19", "-105.95", "1907.06", "Cash Machine Arona"),
            statementRow(
                "TransferWise ID" to "ACCRUAL_CHECKOUT-invoice-26208974",
                "Date Time" to "02-04-2026 15:38:30",
                "Amount" to "-0.28",
                "Running Balance" to "2013.01",
                "Description" to "EUR Assets service fee",
                "Transaction Details Type" to "ACCRUAL_CHARGE",
            ),
        )

    private fun card(
        id: String,
        time: String,
        amount: String,
        balance: String,
        merchant: String,
    ) = statementRow(
        "TransferWise ID" to id,
        "Date Time" to time,
        "Amount" to amount,
        "Running Balance" to balance,
        "Merchant" to merchant,
        "Description" to "Card transaction at $merchant",
        "Transaction Details Type" to "CARD",
    )

    @Test
    fun `the history alone spends the total`() = spends { listOf(history(historyRows)) }

    @Test
    fun `the statement alone spends the total`() = spends { listOf(statement(statementRows, producedAt = later)) }

    @Test
    fun `the history then the statement books each payment once`() =
        spends { listOf(history(historyRows), statement(statementRows, producedAt = later)) }

    @Test
    fun `the statement then the history books each payment once`() =
        spends { listOf(statement(statementRows, producedAt = later), history(historyRows)) }

    @Test
    fun `a fee the history itemises stays a fee when the newer statement counts it in its payment`() =
        runTest {
            for (order in listOf(false, true)) {
                withInMemoryLedger { database ->
                    val files = listOf(history(historyRows), statement(statementRows, producedAt = later))
                    (if (order) files.reversed() else files).forEach { database.import(it) }
                    val balances = database.balances()
                    assertEquals("6.23", balances["Wise Fees EUR"], "$balances")
                    assertEquals("100", balances["Cash Machine EUR"], "$balances")
                }
            }
        }

    /** Whatever order the files come in, and after each is imported again, the Wise account is down by 128.33. */
    private fun spends(files: suspend () -> List<FileBatch>) =
        runTest {
            withInMemoryLedger { database ->
                val read = files()
                read.forEach { database.import(it) }
                database.assertSpentOnce()
                for (file in read) {
                    for (change in listOf(SourceChange.REMOVE, SourceChange.RESTORE)) {
                        val request = ImportRequest(time = AT.onTestDevice(), sourceChanges = mapOf(file.batch.source to change))
                        assertEquals(RequestStatus.SAVED, database.applyRequest(request).status)
                    }
                    database.assertSpentOnce()
                }
            }
        }

    private suspend fun LedgerDatabase.assertSpentOnce() {
        val balances = balances()
        assertEquals("-128.33", balances["Wise EUR"], "$balances")
    }

    @Test
    fun `a row in two history files is recorded by both`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(history(historyRows))
                database
                    .import(
                        history(
                            historyRows + listOf(historyRow("TRANSFER-9", targetName = "Sam Jones")),
                            name = "transaction-history 2024.csv",
                        ),
                    )
                val transaction =
                    database.testReads.ledgerReadsQueries
                        .transactionsForAccount("Harbour Cafe")
                        .awaitAsList()
                        .single()
                assertEquals(
                    2,
                    database.read.ledgerQueries
                        .transactionRecords(transaction.id)
                        .awaitAsList()
                        .size,
                )
                assertEquals("-150.43", database.balances()["Wise EUR"])
            }
        }

    private fun paidTo(
        iban: String,
        row: List<String>,
    ) = row.toMutableList().also { it[STATEMENT_COLUMNS.indexOf("Payee Account Number")] = iban }

    @Test
    fun `an unknown payee account number makes an account that keeps it through a merge`() =
        runTest {
            withInMemoryLedger { database ->
                val iban = WiseFixtures.IBAN
                database.import(statement(listOf(paidTo(iban, statementRows[0]))))
                val made = database.account("Harbour Cafe Sur")
                val monzo = database.createEntity(EntityKind.ACCOUNT, "Monzo EUR", AT.onTestDevice())
                database.mergeEntity(made, monzo, AT.onTestDevice())

                val later = statementRows[1].toMutableList().also { it[STATEMENT_COLUMNS.indexOf("Merchant")] = "A Different Name" }
                database.import(statement(listOf(paidTo(iban, later)), name = "statement_2_EUR.csv"))
                val balances = database.balances()
                assertEquals("128.05", balances["Monzo EUR EUR"], "$balances")
                assertFalse(balances.keys.any { it.startsWith("A Different Name") }, "$balances")
            }
        }

    @Test
    fun `payees whose account numbers share a group each get an account holding theirs`() =
        runTest {
            withInMemoryLedger { database ->
                database
                    .import(
                        statement(
                            listOf(
                                paidTo("NL41 CCBV 1000 5122 15", statementRows[0]),
                                paidTo("BG77 UBBS 8888 1000 3716 51", statementRows[1]),
                            ),
                        ),
                    )
                assertEquals(listOf("NL41CCBV1000512215"), database.identifiers(database.account("Harbour Cafe Sur")))
                assertEquals(listOf("BG77UBBS88881000371651"), database.identifiers(database.account("Cash Machine Arona")))
            }
        }

    @Test
    fun `a payee named first without an account number and then with one is one account holding it`() =
        runTest {
            withInMemoryLedger { database ->
                fun toAlex(row: List<String>) = row.toMutableList().also { it[STATEMENT_COLUMNS.indexOf("Merchant")] = "Alex" }
                database.import(statement(listOf(toAlex(statementRows[0]), paidTo("GB11 ABCD 1234", toAlex(statementRows[1])))))
                val alex = database.account("Alex")
                assertEquals(listOf("GB11ABCD1234"), database.identifiers(alex))
                assertEquals("128.05", database.balances()["Alex EUR"], "${database.accounts()}")
            }
        }
}

package com.moneymanager.core.strategy

import com.moneymanager.core.db.withInMemoryLedger
import com.moneymanager.core.model.EventTime
import com.moneymanager.core.model.Standing
import com.moneymanager.core.model.TransactionIdentifier
import com.moneymanager.core.strategy.WiseFixtures.IBAN
import com.moneymanager.core.strategy.WiseFixtures.OTHER_IBAN
import com.moneymanager.core.strategy.WiseFixtures.account
import com.moneymanager.core.strategy.WiseFixtures.accountHolding
import com.moneymanager.core.strategy.WiseFixtures.accounts
import com.moneymanager.core.strategy.WiseFixtures.balances
import com.moneymanager.core.strategy.WiseFixtures.identifiers
import com.moneymanager.core.strategy.WiseFixtures.import
import com.moneymanager.core.strategy.WiseFixtures.statement
import com.moneymanager.core.strategy.WiseFixtures.statementRow
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.TransitionHandler
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Wise's balance statement, through the built-in Wise Statement CSV strategy. */
class WiseStatementTest {
    @Test
    fun `times are UK time with or without milliseconds and a leading hour zero`() =
        runTest {
            val london = TimeZoneContext.System.get("Europe/London")
            val expected =
                mapOf(
                    "20-04-2026 12:39:52.429" to LocalDateTime(2026, 4, 20, 12, 39, 52, 429_000_000),
                    "10-04-2026 17:47:19" to LocalDateTime(2026, 4, 10, 17, 47, 19),
                    "11-04-2026 9:01:19" to LocalDateTime(2026, 4, 11, 9, 1, 19),
                )
            for ([text, local] in expected) {
                val record = statement(listOf(statementRow("Date Time" to text))).batch.records.single()
                assertEquals(EventTime.Exact(local.toInstant(london, TransitionHandler.USE_OFFSET_BEFORE)), record.time, text)
            }
        }

    @Test
    fun `money in comes into the Wise account`() =
        runTest {
            val row = statementRow("Amount" to "80000.00", "Payer Name" to "A Payer", "Transaction Details Type" to "DEPOSIT")
            assertEquals(mapOf("Wise EUR" to "80000", "A Payer EUR" to "-80000"), booked(row))
        }

    @Test
    fun `a payee account number picks the account holding it whatever the payee is called`() =
        runTest {
            withInMemoryLedger { database ->
                database.accountHolding("Monzo EUR", IBAN)
                database.import(statement(listOf(statementRow("Payee Name" to "A Smith", "Payee Account Number" to IBAN))))
                assertEquals(mapOf("Wise EUR" to "-22.1", "Monzo EUR EUR" to "22.1"), database.balances())
            }
        }

    @Test
    fun `an account number printed in groups is the same number`() =
        runTest {
            withInMemoryLedger { database ->
                database.accountHolding("Monzo EUR", IBAN)
                database
                    .import(
                        statement(
                            listOf(statementRow("Payee Name" to "A Smith", "Payee Account Number" to IBAN.chunked(4).joinToString(" "))),
                        ),
                    )
                assertEquals(mapOf("Wise EUR" to "-22.1", "Monzo EUR EUR" to "22.1"), database.balances())
            }
        }

    @Test
    fun `an account number that is not the one held is not held`() =
        runTest {
            withInMemoryLedger { database ->
                database.accountHolding("Monzo EUR", IBAN)
                database
                    .import(
                        statement(
                            listOf(
                                statementRow("Payee Name" to "A Smith", "Payee Account Number" to OTHER_IBAN.chunked(4).joinToString(" ")),
                            ),
                        ),
                    )
                assertEquals(listOf(OTHER_IBAN), database.identifiers(database.account("A Smith")))
            }
        }

    @Test
    fun `an account number nobody holds makes an account holding it`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(statement(listOf(statementRow("Payee Name" to "A Smith", "Payee Account Number" to IBAN))))
                assertEquals(listOf(IBAN), database.identifiers(database.account("A Smith")))
            }
        }

    @Test
    fun `a payee named like another account but with another account number is another account`() =
        runTest {
            withInMemoryLedger { database ->
                val held = database.accountHolding("Monzo EUR", OTHER_IBAN)
                database.import(statement(listOf(statementRow("Payee Name" to "Monzo EUR", "Payee Account Number" to IBAN))))
                val named = database.accounts().filter { it.startsWith("Monzo EUR") }
                assertEquals(2, named.size, "$named")
                assertEquals(listOf(OTHER_IBAN), database.identifiers(held))
            }
        }

    @Test
    fun `an account number in small letters is the same number`() =
        runTest {
            withInMemoryLedger { database ->
                database.accountHolding("Monzo EUR", IBAN)
                database.import(statement(listOf(statementRow("Payee Name" to "A Smith", "Payee Account Number" to IBAN.lowercase()))))
                assertEquals(mapOf("Wise EUR" to "-22.1", "Monzo EUR EUR" to "22.1"), database.balances())
            }
        }

    @Test
    fun `rows with no account number are named by the payee`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(statement(listOf(statementRow("Payee Name" to "A Smith"))))
                assertTrue(database.identifiers(database.account("A Smith")).isEmpty())
            }
        }

    @Test
    fun `a charge is a fee and interest comes from Wise Interest`() =
        runTest {
            val charge =
                statementRow("TransferWise ID" to "ACCRUAL_CHECKOUT-1", "Amount" to "-0.07", "Transaction Details Type" to "ACCRUAL_CHARGE")
            val interest =
                statementRow("TransferWise ID" to "INTEREST-1", "Amount" to "1.04", "Transaction Details Type" to "ASSETS_DISTRIBUTION")
            assertEquals(mapOf("Wise EUR" to "0.97", "Wise Fees EUR" to "0.07", "Wise Interest EUR" to "-1.04"), booked(charge, interest))
        }

    @Test
    fun `a charge is known by its invoice`() =
        runTest {
            val charge =
                statementRow(
                    "TransferWise ID" to "ACCRUAL_CHECKOUT-invoice-1",
                    "Amount" to "-0.07",
                    "Transaction Details Type" to "ACCRUAL_CHARGE",
                )
            val ids =
                statement(listOf(charge))
                    .batch.records
                    .single()
                    .identifiers
            assertEquals(setOf(TransactionIdentifier("Wise invoice", "ACCRUAL_CHECKOUT-invoice-1")), ids)
        }

    @Test
    fun `a conversion is booked once from its debit`() =
        runTest {
            val debit =
                statementRow(
                    "TransferWise ID" to "BALANCE-1",
                    "Amount" to "-100.00",
                    "Exchange To" to "GBP",
                    "Exchange To Amount" to "85.00",
                    "Transaction Details Type" to "CONVERSION",
                )
            val credit =
                statementRow(
                    "TransferWise ID" to "BALANCE-1",
                    "Amount" to "85.00",
                    "Currency" to "GBP",
                    "Transaction Details Type" to "CONVERSION",
                )
            withInMemoryLedger { database ->
                database.import(statement(listOf(debit)))
                database.import(statement(listOf(credit), name = "statement_2_GBP.csv"))
                assertEquals(mapOf("Wise EUR" to "-100", "Wise GBP" to "85"), database.balances())
            }
            assertTrue(statement(listOf(credit), name = "statement_2_GBP.csv").batch.records.isEmpty())
        }

    @Test
    fun `a statement with or without the investment columns selects the statement strategy`() =
        runTest {
            val investment =
                listOf(
                    "Asset Base Currency Unit Price Amount-0",
                    "Asset Base Currency Unit Price Currency-0",
                    "Effective trade rate-0",
                    "Settlement Currency Unit Price Amount-0",
                    "Settlement Currency Unit Price Currency-0",
                    "Trade Side-0",
                    "Traded Asset Id Type-0",
                    "Traded Asset Id Value-0",
                    "Traded Units-0",
                )
            val plain = statement(listOf(statementRow()))
            val csv =
                listOf(WiseFixtures.STATEMENT_COLUMNS + investment, statementRow() + investment.map { "" })
                    .joinToString("\n") { it.joinToString(",") }
            val reading = readFile(SourceFile("statement_1_EUR.csv", csv.encodeToByteArray()), WiseFixtures.AT)
            assertEquals("Wise Statement CSV", plain.batch.reading.strategy)
            assertEquals(
                "Wise Statement CSV",
                (reading as FileReading.Read)
                    .file.batch.reading.strategy,
            )
        }

    @Test
    fun `the running balance is the Wise account's balance in that currency`() =
        runTest {
            val line =
                statement(listOf(statementRow()))
                    .batch.records
                    .single()
                    .lines
                    .single { it.standing is Standing.Stated }
            assertEquals("431.74", line.amount.toString())
        }

    private suspend fun booked(vararg rows: List<String>): Map<String, String> =
        withInMemoryLedger { database ->
            database.import(statement(rows.toList()))
            database.balances()
        }
}

package com.moneymanager.csvimporter

import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.ImportRecord
import com.moneymanager.domain.model.Standing
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Instant

/** The built-in American Express strategies, on the records of its QIF statements and the lines of its PDF ones. */
class AmericanExpressTest {
    @Test
    fun `a QIF purchase goes from the card to the merchant and keeps its reference and dates`() =
        runTest {
            val record = qif(Row("SAINSBURY'S SUPERMARKET LONDON", "-16.10", " GOODS Process Date 19/03/2020", "10698290"))
            assertEquals(listOf("American Express" to "-16.1", "SAINSBURY'S SUPERMARKET LONDON" to "16.1"), record.amounts())
            assertEquals("SAINSBURY'S SUPERMARKET LONDON", record.description)
            assertEquals("10698290", record.attributes["Reference"])
            assertEquals("19/03/2020", record.attributes["Process date"])
            assertEquals("GOODS", record.attributes["Merchant type"])
        }

    @Test
    fun `the QIF strategy names the card account itself whatever folder the file came from`() =
        runTest {
            val record = qif(Row("AMAZON.CO.UK", "-9.99", " GOODS Process Date 19/03/2020"), account = FOLDER)
            assertEquals("American Express", record.lines.single { it.standing == Standing.Own }.accountName())
        }

    @Test
    fun `a QIF payment to the card names no payer`() =
        runTest {
            val record = qif(Row("PAYMENT RECEIVED - THANK YOU", "1574.62", "  Process Date 02/04/2020"))
            // Amex never says who paid: the engine finds the paying bank's record.
            assertEquals(listOf(null to "-1574.62", "American Express" to "1574.62"), record.amounts())
            assertNull(record.attributes["Merchant type"])
        }

    @Test
    fun `a QIF refund names its merchant`() =
        runTest {
            val record = qif(Row("ZIPCAR WIMBLEDON", "45.00", "  Process Date 23/03/2020"))
            assertEquals(listOf("ZIPCAR WIMBLEDON" to "-45", "American Express" to "45"), record.amounts())
        }

    @Test
    fun `a QIF statement is recognised by the process date and one of another bank is not`() =
        runTest {
            val amex = readFile(SourceFile("statement.qif", qifOf(Row("ZIPCAR WIMBLEDON", "-45.00", "  Process Date 21/03/2020"))), NOW)
            assertEquals(
                "American Express QIF",
                assertIs<FileReading.Read>(amex)
                    .file.batch.reading.strategy,
            )
            val other = readFile(SourceFile("statement.qif", qifOf(Row("Tesco", "-5.00", ""))), NOW)
            assertEquals(FileReading.NotRecognised, other)
        }

    @Test
    fun `a PDF purchase goes from the card to the merchant dated in the statement year or the one before`() =
        runTest {
            val records =
                pdf(
                    HEADER_2013,
                    "Dec 20 Dec 21 SAINSBURY'S SUPERMARKET LONDON                                                      15.40",
                    "Jan 2  Jan 3  AMAZON.CO.UK                                                                            1,005.89",
                )
            assertEquals(listOf(LocalDate(2012, 12, 20), LocalDate(2013, 1, 2)), records.map { (it.time as EventTime.DateOnly).date })
            assertEquals(listOf("American Express" to "-15.4", "SAINSBURY'S SUPERMARKET LONDON" to "15.4"), records[0].amounts())
            assertEquals("SAINSBURY'S SUPERMARKET LONDON", records[0].description)
            assertEquals(listOf("American Express" to "-1005.89", "AMAZON.CO.UK" to "1005.89"), records[1].amounts())
        }

    @Test
    fun `the PDF strategy names the card account itself whatever folder the file came from`() =
        runTest {
            val record =
                pdf(HEADER_2013, "Jan 2  Jan 3  AMAZON.CO.UK                                                 9.99", account = FOLDER)
                    .single()
            assertEquals("American Express", record.lines.single { it.standing == Standing.Own }.accountName())
        }

    @Test
    fun `the 2008 layout has one date with the month in full`() =
        runTest {
            val record =
                pdf(
                    "EXAMPLE CARDHOLDER                             xxxx-xxxxxx-05678              15/03/08",
                    "February 28         WM MORRISONS STORES - CAMDEN, LONDON NW1                                29.29",
                ).single()
            assertEquals(EventTime.DateOnly(LocalDate(2008, 2, 28)), record.time)
            assertEquals("WM MORRISONS STORES - CAMDEN, LONDON NW1", record.description)
        }

    @Test
    fun `a PDF payment to the card names no payer`() =
        runTest {
            val record =
                pdf(
                    HEADER_2013,
                    "Jan 2  Jan 2  PAYMENT RECEIVED - THANK YOU                                                       2,609.36",
                    "CR",
                ).single()
            assertEquals(listOf(null to "-2609.36", "American Express" to "2609.36"), record.amounts())
        }

    @Test
    fun `a foreign refund is a credit marked after its currency with its rate and fee`() =
        runTest {
            val record =
                pdf(
                    HEADER_2013,
                    "Aug 25 Aug 25 PAYPAL *INDIEGOGO    35314369001                                     695.00              460.07",
                    "UNITED STATES DOLLAR                  CR",
                    "Exchange Rate 1.5558 + Nonsterling Transaction Fee 13.36",
                ).single()
            assertEquals(listOf("PAYPAL *INDIEGOGO    35314369001" to "-460.07", "American Express" to "460.07"), record.amounts())
            assertEquals("PAYPAL *INDIEGOGO    35314369001", record.description)
            assertEquals("695.00", record.attributes["Foreign amount"])
            assertEquals("1.5558", record.attributes["Exchange rate"])
            assertEquals("13.36", record.attributes["Foreign fee"])
        }

    @Test
    fun `a section total ends the row before it so a credit total does not mark it`() =
        runTest {
            val record =
                pdf(
                    HEADER_2013,
                    "Sep 18 Sep 18 ODEON BFI IMAX BOOKIT  MANCHESTER                                                    62.10",
                    "Total of new transactions for EXAMPLE CARDHOLDER                                                      82.77",
                    "CR",
                ).single()
            assertEquals(listOf("American Express" to "-62.1", "ODEON BFI IMAX BOOKIT  MANCHESTER" to "62.1"), record.amounts())
        }

    @Test
    fun `the same purchase twice on one statement is two records`() =
        runTest {
            val line = "Jan 5  Jan 6  TFL TRAVEL CHARGE                                                                    2.40"
            val records = pdf(HEADER_2013, line, line)
            assertEquals(2, records.size)
            assertEquals(records[0].amounts(), records[1].amounts())
        }

    @Test
    fun `a line that moves nothing is skipped`() =
        runTest {
            val nothing = "Apr 30 Apr 30 DEBIT ADJUSTMENT FOR MONEYBACK                                            0.00"
            val purchase = "Jan 5  Jan 6  TFL TRAVEL CHARGE                                                                    2.40"
            assertEquals(listOf("TFL TRAVEL CHARGE"), pdf(HEADER_2013, nothing, purchase).map { it.description })
            val qif =
                qifOf(Row("ADJUSTMENT", "0.00", " GOODS Process Date 19/03/2020"), Row("TESCO", "-2.35", " GOODS Process Date 19/03/2020"))
            assertEquals(listOf("TESCO"), records(SourceFile("statement.qif", qif), "American Express QIF").map { it.description })
        }

    private data class Row(
        val payee: String,
        val amount: String,
        val memo: String,
        val reference: String = "10550530",
    )

    private fun qifOf(vararg rows: Row): ByteArray =
        buildString {
            appendLine("!Type:Bank")
            for (row in rows) {
                appendLine("D19/03/2020")
                appendLine("T${row.amount}")
                appendLine("P${row.payee}")
                appendLine("M${row.memo}")
                appendLine("N${row.reference}")
                appendLine("^")
            }
        }.encodeToByteArray()

    private suspend fun qif(
        row: Row,
        account: AccountRecord? = null,
    ): ImportRecord = records(SourceFile("statement.qif", qifOf(row), account), "American Express QIF").single()

    private suspend fun pdf(
        vararg lines: String,
        account: AccountRecord? = null,
    ): List<ImportRecord> =
        records(SourceFile("statement.pdf", ByteArray(0), account, mapOf(0 to listOf(WEBSITE) + lines)), "American Express PDF")

    private suspend fun records(
        file: SourceFile,
        strategy: String,
    ): List<ImportRecord> {
        val reading = assertIs<FileReading.Read>(readFile(file, NOW))
        assertEquals(strategy, reading.file.batch.reading.strategy)
        assertEquals(emptyList(), reading.file.batch.unread)
        return reading.file.batch.records
    }

    private companion object {
        val NOW = Instant.parse("2026-12-19T00:00:00Z")
        val FOLDER = AccountRecord(listOf(Fact("Statements")), emptyList())
        const val WEBSITE = "americanexpress.co.uk"
        const val HEADER_2013 = "EXAMPLE CARDHOLDER                           xxxx-xxxxxx-01234            19/01/13"
    }
}

package com.moneymanager.csvimporter

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.domain.model.EventTime
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importer.applyRequest
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Instant

/** Crypto.com's older card statement, a workbook in pounds, through the built-in Crypto.com Card Excel strategy. */
class CryptoComWorkbookTest {
    @Test
    fun `the workbook selects its strategy by its name and columns with the trailing space of its heading`() =
        runTest {
            assertEquals("Crypto.com Card Excel", workbook(SPOTIFY).batch.reading.strategy)
        }

    @Test
    fun `a purchase is paid by the card to the merchant without the city and country after it`() =
        runTest {
            val file = workbook(SPOTIFY)
            assertEquals(
                "Spotify UK",
                file.batch.records
                    .single()
                    .description,
            )
            withInMemoryLedger { database ->
                database.import(file)
                assertEquals(mapOf("$CARD GBP" to "-4.5", "Spotify UK GBP" to "4.5"), database.balances())
            }
        }

    @Test
    fun `a payment through Curve keeps the name Curve gives the merchant`() =
        runTest {
            withInMemoryLedger { database ->
                database
                    .import(
                        workbook(
                            row("11/27/2021", "10:00:00", "POS Signature Purchase", "CRV*Card verification    London         GBR", "-1.5"),
                        ),
                    )
                assertEquals(mapOf("$CARD GBP" to "-1.5", "CRV*Card verification GBP" to "1.5"), database.balances())
            }
        }

    @Test
    fun `a row with no card acceptor is a top-up from somewhere it does not say`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(workbook(row("12/03/2021", "06:20:49", "Batch Credit Funds Transfer", "", "245.86")))
                assertEquals(mapOf("$CARD GBP" to "245.86", "$UNIDENTIFIED GBP" to "-245.86"), database.balances())
            }
        }

    @Test
    fun `a card load is a top-up too and is described by what is left of the acceptor`() =
        runTest {
            val file = workbook(row("11/26/2021", "14:34:00", "LdExtDbCr", "                                        GBR", "200.0"))
            assertEquals(
                "GBR",
                file.batch.records
                    .single()
                    .description,
            )
            withInMemoryLedger { database ->
                database.import(file)
                assertEquals(mapOf("$CARD GBP" to "200", "$UNIDENTIFIED GBP" to "-200"), database.balances())
            }
        }

    @Test
    fun `a transfer from a linked card whose acceptor is only a country is a top-up from somewhere it does not say`() =
        runTest {
            withInMemoryLedger { database ->
                database
                    .import(
                        workbook(
                            row(
                                "01/02/2024",
                                "08:00:00",
                                "Linked Card to Card Transfer",
                                "                                        GBR",
                                "100.0",
                            ),
                        ),
                    )
                assertEquals(mapOf("$CARD GBP" to "100", "$UNIDENTIFIED GBP" to "-100"), database.balances())
            }
        }

    @Test
    fun `a card checked for nothing moves nothing`() =
        runTest {
            val file =
                workbook(
                    row("11/26/2021", "14:21:29", "POS Signature Purchase", "CRV*Card verification    London         GBR", "0.0"),
                    SPOTIFY,
                )
            assertEquals(listOf("Spotify UK"), file.batch.records.map { it.description })
        }

    @Test
    fun `the time joins the date and time columns in UTC`() =
        runTest {
            val file =
                workbook(row("11/26/2021", "14:21:29", "POS Signature Purchase", "CRV*Card verification    London         GBR", "-0.01"))
            assertEquals(
                EventTime.Exact(Instant.parse("2021-11-26T14:21:29Z")),
                file.batch.records
                    .single()
                    .time,
            )
        }

    @Test
    fun `two payments of one amount that settled together are two`() =
        runTest {
            withInMemoryLedger { database ->
                fun payment() = row("02/17/2026", "00:10:00", "POS Signature Purchase", "Bookshop    London         GBR", "-5.0")
                database.import(workbook(payment(), payment()))
                assertEquals("-10", database.balances()["$CARD GBP"])
            }
        }

    private suspend fun LedgerDatabase.import(file: FileBatch) {
        val result = applyRequest(ImportRequest(listOf(file), AT.onTestDevice()))
        assertEquals(RequestStatus.SAVED, result.status, "$result")
    }

    private suspend fun LedgerDatabase.balances(): Map<String, String> =
        testReads.ledgerReadsQueries
            .allCountedLegs()
            .awaitAsList()
            .groupBy { "${it.account} ${it.asset}" }
            .mapValues { [_, legs] -> legs.sumOf { it.amount.toBigDecimal() }.stripTrailingZeros().toPlainString() }
            .filterValues { it != "0" }

    private suspend fun workbook(vararg rows: List<String>): FileBatch {
        val bytes =
            ByteArrayOutputStream().use { out ->
                XSSFWorkbook().use { book ->
                    val sheet = book.createSheet("Sheet1")
                    (listOf(COLUMNS) + rows).forEachIndexed { r, values ->
                        val row = sheet.createRow(r)
                        values.forEachIndexed { c, value -> row.createCell(c).setCellValue(value) }
                    }
                    book.write(out)
                }
                out.toByteArray()
            }
        val read = readFile(SourceFile("Card Transaction History.xlsx", bytes), AT)
        return assertIs<FileReading.Read>(read, "$read").file
    }

    private companion object {
        val AT: Instant = Instant.parse("2026-12-20T00:00:00Z")
        const val CARD = "Crypto.com Card"
        const val UNIDENTIFIED = "Unidentified"
        val COLUMNS =
            listOf(
                "Transaction Date",
                "Transaction Time",
                "Service Abbreviation",
                "Card Acceptor Name",
                "Description",
                "Merchant Category Code",
                "Amount Processed",
                "Available Balance",
                "Currency ",
                "Amount Requested",
            )

        @Suppress("LongParameterList")
        fun row(
            date: String,
            time: String,
            service: String,
            acceptor: String,
            amount: String,
        ): List<String> = listOf(date, time, service, acceptor, service, "5411.0", amount, "100.0", "GBP", amount)

        val SPOTIFY = row("11/27/2021", "09:12:00", "POS Signature Purchase", "Spotify UK               Stockholm      SWE", "-4.5")
    }
}

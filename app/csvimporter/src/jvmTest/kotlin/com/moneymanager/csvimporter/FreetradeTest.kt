package com.moneymanager.csvimporter

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.domain.model.EventTime
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportReport
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importer.applyRequest
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Instant

/**
 * Freetrade's activity export through the built-in Freetrade CSV strategy. The file's name is all that tells an ISA export
 * from a GIA one. A top-up names no bank, so the bank's record of paying Freetrade fills it in, whichever comes first.
 */
class FreetradeTest {
    @Test
    fun `an ISA export books cash and shares on the ISA account`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(export(STATEMENT, BUY, TOP_UP, INTEREST))
                assertEquals(
                    mapOf(
                        "Freetrade ISA GBP" to "1.38",
                        "Freetrade ISA EXFD" to "202",
                        "$UNIDENTIFIED GBP" to "-1000",
                        "Freetrade Interest GBP" to "-0.02",
                    ),
                    database.balances(),
                )
            }
        }

    @Test
    fun `a purchase is a trade within the account in UTC`() =
        runTest {
            val record = export(BUY).batch.records.single()
            assertEquals(EventTime.Exact(Instant.parse("2026-03-02T08:49:09.042Z")), record.time)
            assertEquals("Example Fund", record.description)
            assertEquals(listOf(true, true), record.lines.map { it.exchanged })
            withInMemoryLedger { database ->
                database.import(export(BUY))
                assertEquals(mapOf("Freetrade ISA GBP" to "-998.64", "Freetrade ISA EXFD" to "202"), database.balances())
            }
        }

    @Test
    fun `a sale gives up the shares for the total`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(export(TOP_UP, BUY, order("SELL", "2026-04-02T10:12:44.120Z", "200.00", "40.00000000")))
                assertEquals(mapOf("GBP" to "201.36", "EXFD" to "162"), database.balances("Freetrade ISA"))
            }
        }

    @Test
    fun `stamp duty in the total is not charged again`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(export(TOP_UP, order("BUY", "2026-03-02T08:49:09.042Z", "500.00", "10.00000000", stampDuty = "2.50")))
                assertEquals(mapOf("GBP" to "500", "EXFD" to "10"), database.balances("Freetrade ISA"))
            }
        }

    @Test
    fun `a dividend and a withdrawal stay cash whatever ticker and quantity they name`() =
        runTest {
            val dividend =
                row(
                    "Title" to "Example Fund",
                    "Type" to "DIVIDEND",
                    "Timestamp" to "2026-03-28T18:45:00.000Z",
                    "Account Currency" to "GBP",
                    "Total Amount in Account Currency" to "3.00",
                    "Ticker" to "EXFD",
                    "Quantity" to "10.00000000",
                )
            val reit = cash("Example REIT", "PROPERTY", "2026-03-29T18:45:00.000Z", "2.00")
            val withdrawal = cash("Withdrawal", "WITHDRAWAL", "2026-04-18T18:09:12.259Z", "500.00")
            withInMemoryLedger { database ->
                database.import(export(TOP_UP, dividend, reit, withdrawal))
                assertEquals(mapOf("GBP" to "505"), database.balances("Freetrade ISA"))
                assertEquals(mapOf("GBP" to "-5"), database.balances("Freetrade Dividends"))
                assertEquals(mapOf("GBP" to "-500"), database.balances(UNIDENTIFIED))
            }
        }

    @Test
    fun `a free share costs the account no cash`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(export(TOP_UP, order("BUY", "2026-01-21T15:14:54.175Z", "4.95", "1.00000000", type = "FREESHARE_ORDER")))
                assertEquals(mapOf("GBP" to "1000", "EXFD" to "1"), database.balances("Freetrade ISA"))
                assertEquals(mapOf("GBP" to "-4.95"), database.balances("Freetrade Free Shares"))
            }
        }

    @Test
    fun `the file name picks the account`() =
        runTest {
            assertEquals("Freetrade CSV", export(TOP_UP, name = GIA).batch.reading.strategy)
            withInMemoryLedger { database ->
                database.import(export(TOP_UP, name = GIA))
                assertEquals(mapOf("GBP" to "1000"), database.balances("Freetrade GIA"))
                assertEquals(emptyMap(), database.balances("Freetrade ISA"))
            }
        }

    @Test
    fun `a file naming neither account type imports nothing rather than guessing`() =
        runTest {
            assertEquals(FileReading.NotRecognised, readFreetrade("activity.csv", listOf(TOP_UP)))
            assertEquals(FileReading.NotRecognised, readFreetrade("visa.csv", listOf(TOP_UP)))
        }

    @Test
    fun `the one strategy keeps each export on its own account`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(export(TOP_UP), export(cash("Top up", "TOP_UP", "2026-03-05T10:00:00.000Z", "50.00"), name = GIA))
                assertEquals(mapOf("GBP" to "1000"), database.balances("Freetrade ISA"))
                assertEquals(mapOf("GBP" to "50"), database.balances("Freetrade GIA"))
            }
        }

    @Test
    fun `a purchase on a GIA export is a trade within the GIA account`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(export(TOP_UP, BUY, name = GIA))
                assertEquals(mapOf("GBP" to "1.36", "EXFD" to "202"), database.balances("Freetrade GIA"))
            }
        }

    @Test
    fun `an export of nothing but statements imports without error`() =
        runTest {
            val read = assertIs<FileReading.Read>(readFreetrade(GIA, listOf(STATEMENT)))
            assertEquals(emptyList(), read.file.batch.records)
            assertEquals(1, read.file.skipped.size)
            withInMemoryLedger { database ->
                database.import(read.file)
                assertEquals(emptyMap(), database.balances())
            }
        }

    @Test
    fun `equal top-ups days apart are both kept`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(export(TOP_UP, cash("Top up", "TOP_UP", "2026-03-02T10:28:23.178Z", "1000.00")))
                assertEquals(mapOf("GBP" to "2000"), database.balances("Freetrade ISA"))
            }
        }

    @Test
    fun `a row of an unknown type is an error rather than dropped`() =
        runTest {
            withInMemoryLedger { database ->
                val report = database.request(export(TOP_UP, cash("Something new", "SOMETHING_NEW", "2026-03-03T10:00:00.000Z", "5.00")))
                assertEquals(RequestStatus.REFUSED, report.status, "$report")
                assertEquals(emptyMap(), database.balances())
            }
        }

    @Test
    fun `a later export overlapping an earlier one adds only what is new`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(export(BUY, TOP_UP, name = "freetrade_ISA_all_activity_max_01-04-2026.csv"))
                database.import(export(cash("Top up", "TOP_UP", "2026-05-01T10:00:00.000Z", "15.00"), BUY, TOP_UP))
                assertEquals(mapOf("GBP" to "16.36", "EXFD" to "202"), database.balances("Freetrade ISA"))
            }
        }

    @Test
    fun `re-importing changes nothing`() =
        runTest {
            withInMemoryLedger { database ->
                val file = export(STATEMENT, BUY, TOP_UP, INTEREST)
                database.import(file)
                val before = database.balances()
                database.import(file)
                assertEquals(before, database.balances())
            }
        }

    @Test
    fun `a top-up the bank statement already records counts once`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(bank(bankRow(payee = "Freetrade ISA")))
                database.import(export(TOP_UP))
                assertEquals(mapOf("Bank GBP" to "-1000", "Freetrade ISA GBP" to "1000"), database.balances())
            }
        }

    @Test
    fun `a top-up the bank paid to the broker is one transfer into the ISA with the bank imported first`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(bank(bankRow()))
                database.import(export(TOP_UP))
                database.assertOneTransferIntoTheIsa()
            }
        }

    @Test
    fun `a top-up the bank paid to the broker is one transfer into the ISA with the export imported first`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(export(TOP_UP))
                database.import(bank(bankRow()))
                database.assertOneTransferIntoTheIsa()
            }
        }

    @Test
    fun `a top-up pairs with the bank payment nearest it rather than an earlier one`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(bank(bankRow(date = "2026-02-28", payee = "Landlord"), bankRow()))
                database.import(export(TOP_UP))
                assertEquals(mapOf("Bank GBP" to "-2000", "Landlord GBP" to "1000", "Freetrade ISA GBP" to "1000"), database.balances())
            }
        }

    @Test
    fun `a top-up with no bank payment of its amount near it stays on its placeholder`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(bank(bankRow(date = "2026-01-01")))
                database.import(export(TOP_UP))
                assertEquals(
                    mapOf(
                        "Bank GBP" to "-1000",
                        "Freetrade Limited GBP" to "1000",
                        "Freetrade ISA GBP" to "1000",
                        "$UNIDENTIFIED GBP" to "-1000",
                    ),
                    database.balances(),
                )
            }
        }

    @Test
    fun `re-importing the export keeps a top-up one transfer into the ISA`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(bank(bankRow()))
                val export = export(TOP_UP)
                database.import(export)
                database.import(export)
                database.assertOneTransferIntoTheIsa()
            }
        }

    @Test
    fun `a top-up never pairs with a payment both its ends record`() =
        runTest {
            withInMemoryLedger { database ->
                // Nearer the top-up than the broker payment, but both ends' statements record it: it names both its ends.
                database.import(bank(bankRow(payee = "Savings"), bankRow(date = "2026-03-02")))
                database.import(savings(listOf("2026-03-01", "1000.00", "GBP", "Bank")))
                database.import(export(TOP_UP))
                assertEquals(
                    mapOf("Bank GBP" to "-2000", "Savings GBP" to "1000", "Freetrade ISA GBP" to "1000"),
                    database.balances(),
                )
            }
        }

    @Test
    fun `re-importing the bank statement keeps a top-up one transfer into the ISA`() =
        runTest {
            withInMemoryLedger { database ->
                val bank = bank(bankRow())
                database.import(bank)
                database.import(export(TOP_UP))
                database.import(bank)
                database.assertOneTransferIntoTheIsa()
            }
        }

    @Test
    fun `re-importing the bank statement keeps both of two like top-ups`() =
        runTest {
            withInMemoryLedger { database ->
                val bank = bank(bankRow())
                database.import(bank)
                database.import(export(TOP_UP, cash("Top up", "TOP_UP", "2026-03-02T10:28:23.178Z", "1000.00")))
                val before = database.balances()
                assertEquals("2000", before["Freetrade ISA GBP"])
                database.import(bank)
                assertEquals(before, database.balances())
            }
        }

    private suspend fun LedgerDatabase.assertOneTransferIntoTheIsa() =
        assertEquals(mapOf("Bank GBP" to "-1000", "Freetrade ISA GBP" to "1000"), balances())

    private suspend fun LedgerDatabase.request(vararg files: FileBatch): ImportReport =
        applyRequest(ImportRequest(files.toList(), AT.onTestDevice()))

    private suspend fun LedgerDatabase.import(vararg files: FileBatch) {
        val result = request(*files)
        assertEquals(RequestStatus.SAVED, result.status, "$result")
    }

    /** Every counted balance that isn't zero, by account and asset: `"Bank GBP"`. */
    private suspend fun LedgerDatabase.balances(): Map<String, String> =
        testReads.ledgerReadsQueries
            .allCountedLegs()
            .awaitAsList()
            .groupBy { "${it.account} ${it.asset}" }
            .mapValues { [_, legs] -> legs.sumOf { it.amount.toBigDecimal() }.stripTrailingZeros().toPlainString() }
            .filterValues { it != "0" }

    /** The balances of [account], by asset. */
    private suspend fun LedgerDatabase.balances(account: String): Map<String, String> =
        balances().filterKeys { it.startsWith("$account ") }.mapKeys { [key, _] -> key.removePrefix("$account ") }

    private suspend fun export(
        vararg rows: List<String>,
        name: String = ISA,
    ): FileBatch = assertIs<FileReading.Read>(readFreetrade(name, rows.toList())).file

    private suspend fun readFreetrade(
        name: String,
        rows: List<List<String>>,
    ): FileReading = readFile(SourceFile(name, csv(COLUMNS, rows).encodeToByteArray()), AT)

    private suspend fun bank(vararg rows: List<String>): FileBatch = other("bank.csv", BANK_COLUMNS, BANK, rows.toList())

    private suspend fun savings(vararg rows: List<String>): FileBatch = other("savings.csv", SAVINGS_COLUMNS, SAVINGS, rows.toList())

    private suspend fun other(
        name: String,
        columns: List<String>,
        strategy: String,
        rows: List<List<String>>,
    ): FileBatch {
        val read = readFile(SourceFile(name, csv(columns, rows).encodeToByteArray()), AT, listOf(StrategyJson.read(strategy)))
        return assertIs<FileReading.Read>(read, "$read").file
    }

    private companion object {
        val AT: Instant = Instant.parse("2026-12-20T00:00:00Z")
        const val UNIDENTIFIED = "Unidentified"
        const val ISA = "freetrade_ISA_all_activity_max_07-11-2026.csv"
        const val GIA = "freetrade_GIA_all_activity_max_07-11-2026.csv"

        val COLUMNS =
            (
                "Title,Type,Timestamp,Account Currency,Total Amount in Account Currency,Buy / Sell,Ticker,ISIN," +
                    "Price per Share in Account Currency,Stamp Duty,Quantity,Venue,Order ID,Order Type,Instrument Currency," +
                    "Total Amount in Instrument Currency,Price per Share,FX Rate,Base FX Rate,FX Fee (BPS),FX Fee Amount," +
                    "Dividend Ex Date,Dividend Pay Date,Dividend Eligible Quantity,Dividend Amount Per Share," +
                    "Dividend Gross Distribution Amount,Dividend Net Distribution Amount,Dividend Withheld Tax Percentage," +
                    "Dividend Withheld Tax Amount,Stock Split Ex Date,Stock Split Pay Date,Stock Split New ISIN," +
                    "Stock Split Rate of Share Outturn From,Stock Split Rate of Share Outturn To," +
                    "Stock Split Maintain Holding of Initial ISIN,Stock Split New Share Quantity," +
                    "Stock Split Rate of Cash Outturn Amount,Stock Split Rate of Cash Outturn Currency," +
                    "Stock Split Cash Outturn Received Amount,Stock Split Has Fractional Payout," +
                    "Stock Split Rate of Fractional Payout Amount,Stock Split Rate of Fractional Payout Currency," +
                    "Stock Split Fractional Payout Cash Received Amount,Stock Split Fractional Payout Cash Received Currency"
            ).split(",")

        val BANK_COLUMNS = listOf("Date", "Amount", "Currency", "Payee")
        val SAVINGS_COLUMNS = listOf("Date", "Amount", "Currency", "Payer")

        /** A bank whose statement names whom it paid. */
        val BANK = statement("A bank", "Bank", BANK_COLUMNS, "-{Amount}", "{Payee}")

        /** Savings whose statement names who paid in. */
        val SAVINGS = statement("Savings", "Savings", SAVINGS_COLUMNS, "{Amount}", "{Payer}")

        fun statement(
            name: String,
            account: String,
            columns: List<String>,
            amount: String,
            other: String,
        ) = """
            {
              "name": "$name",
              "recognise": { "kind": "csv", "columns": ${columns.joinToString(",", "[", "]") { "\"$it\"" }} },
              "rules": [
                {
                  "then": {
                    "time": { "read": "{Date}", "formats": ["yyyy-MM-dd"], "zone": "UTC" },
                    "lines": {
                      "own": { "is": "own", "account": { "name": "$account" }, "asset": { "currency": "{Currency}" }, "amount": "$amount" },
                      "other": { "is": "claimed", "account": { "name": "$other" } }
                    }
                  }
                }
              ]
            }
            """

        fun bankRow(
            date: String = "2026-03-01",
            payee: String = "Freetrade Limited",
        ) = listOf(date, "1000.00", "GBP", payee)

        fun csv(
            columns: List<String>,
            rows: List<List<String>>,
        ) = (listOf(columns) + rows).joinToString("\n") { row -> row.joinToString(",") { if (',' in it) "\"$it\"" else it } }

        fun row(vararg cells: Pair<String, String>): List<String> {
            val byColumn = cells.toMap()
            return COLUMNS.map { byColumn[it].orEmpty() }
        }

        fun cash(
            title: String,
            type: String,
            time: String,
            total: String,
        ) = row(
            "Title" to title,
            "Type" to type,
            "Timestamp" to time,
            "Account Currency" to "GBP",
            "Total Amount in Account Currency" to total,
        )

        @Suppress("LongParameterList")
        fun order(
            side: String,
            time: String,
            total: String,
            quantity: String,
            type: String = "ORDER",
            stampDuty: String = "0.00",
        ) = row(
            "Title" to "Example Fund",
            "Type" to type,
            "Timestamp" to time,
            "Account Currency" to "GBP",
            "Total Amount in Account Currency" to total,
            "Buy / Sell" to side,
            "Ticker" to "EXFD",
            "ISIN" to "GB0000000001",
            "Stamp Duty" to stampDuty,
            "Quantity" to quantity,
            "Venue" to "London Stock Exchange",
            "Order ID" to "ORDER$time",
        )

        val STATEMENT = row("Title" to "October Statement", "Type" to "MONTHLY_STATEMENT", "Timestamp" to "2026-11-01T00:00:00.000Z")
        val TOP_UP = cash("Top up", "TOP_UP", "2026-03-01T10:28:23.178Z", "1000.00")
        val INTEREST = cash("Interest", "INTEREST_FROM_CASH", "2026-02-16T00:00:00.000Z", "0.02")
        val BUY = order("BUY", "2026-03-02T08:49:09.042Z", "998.64", "202.00000000")
    }
}

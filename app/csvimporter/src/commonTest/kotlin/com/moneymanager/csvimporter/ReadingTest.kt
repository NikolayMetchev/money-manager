package com.moneymanager.csvimporter

import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.LineAccount
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.Unread
import com.moneymanager.domain.model.rules.FileKind
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant

class ReadingTest {
    private val columns = listOf("Date", "Id", "Amount", "Fee", "Currency")
    private val time = """"time": { "read": "{Date}", "formats": ["yyyy-MM-dd"] }"""

    @Test
    fun `a claim without an amount balances the record`() {
        val strategy = csvStrategy(columns, """[{ "then": { $time, $PAYMENT } }]""")
        assertEquals(
            listOf("Bank" to "-5", "Shop" to "5"),
            strategy
                .readRows(listOf("2026-01-02", "", "-5.00"))
                .records
                .single()
                .amounts(),
        )
    }

    @Test
    fun `givers come before receivers`() {
        val strategy = csvStrategy(columns, """[{ "then": { $time, $PAYMENT } }]""")
        assertEquals(
            listOf("Shop" to "-5", "Bank" to "5"),
            strategy
                .readRows(listOf("2026-01-02", "", "5"))
                .records
                .single()
                .amounts(),
        )
    }

    @Test
    fun `a fee is charged to the own line and the claim balances what is left`() {
        val strategy =
            csvStrategy(
                columns,
                """[{ "then": { $time, $PAYMENT } },
                    { "if": [{ "value": "{Fee}", "blank": false }], "then": { "lines": { "fee": { "is": "fee", "amount": "{Fee}" } } } }]""",
            )
        val record = strategy.readRows(listOf("2026-01-02", "", "-5", "1")).records.single()
        assertEquals(listOf("Bank" to "-5", "Shop" to "4", null to "1"), record.amounts())
        assertEquals(LineAccount.FeeOf(0), record.lines.last().account)
    }

    @Test
    fun `a line of no amount is left out`() {
        val strategy =
            csvStrategy(
                columns,
                """[{ "then": { $time, $PAYMENT } }, { "then": { "lines": { "fee": { "is": "fee", "amount": "{Fee}" } } } }]""",
            )
        assertEquals(
            2,
            strategy
                .readRows(listOf("2026-01-02", "", "-5", "0.00"))
                .records
                .single()
                .lines.size,
        )
    }

    @Test
    fun `rows with the same key are one record and a window keeps far ones apart`() {
        val strategy =
            csvStrategy(
                columns,
                """[{ "then": { "time": { "read": "{Date}", "formats": ["yyyy-MM-dd HH:mm"], "zone": "UTC" },
                                "record": { "key": "{Id}", "within": 60 },
                                "lines": { "leg": { "is": "own", "account": { "name": "Exchange" },
                                                    "asset": { "ticker": "{Currency}" }, "amount": "{Amount}" } } } }]""",
            )
        val output =
            strategy.readRows(
                listOf("2026-01-02 10:00", "t1", "-100", "", "GBP"),
                listOf("2026-01-02 10:00", "t1", "0.05", "", "ETH"),
                listOf("2026-01-02 12:00", "t1", "0.01", "", "ETH"),
            )
        assertEquals(listOf(2, 1), output.records.map { it.lines.size })
        assertEquals(
            setOf(SourceRow(0, 1), SourceRow(0, 2)),
            output.records
                .first()
                .lines
                .flatMap { it.rows }
                .toSet(),
        )
    }

    @Test
    fun `a row with a time that fits no format is unread and says why`() {
        val strategy = csvStrategy(columns, """[{ "then": { $time, $PAYMENT } }]""")
        val output = strategy.readRows(listOf("02/01/2026", "", "-5"))
        assertEquals(listOf(Unread(SourceRow(0, 1), "\"02/01/2026\" fits none of the time's formats")), output.unread)
    }

    @Test
    fun `a row that no rule gives a line is unread`() {
        val strategy = csvStrategy(columns, """[{ "then": { $time } }]""")
        assertEquals(listOf(Unread(SourceRow(0, 1), "No rule gave it any lines")), strategy.readRows(listOf("2026-01-02", "", "-5")).unread)
    }

    @Test
    fun `an amount in minor units is read in the currency's decimals`() {
        val strategy =
            csvStrategy(
                columns,
                """[{ "then": { $time, "lines": { "own": { "is": "own", "account": { "name": "Bank" }, "asset": { "currency": "{Currency}" },
                                                     "amount": { "minor": "{Amount}", "of": "{Currency}" } },
                                             "other": { "is": "claimed" } } } }]""",
            )
        val amounts = strategy.readRows(listOf("2026-01-02", "", "-1234", "", "GBP"), listOf("2026-01-02", "", "-1234", "", "JPY")).records
        assertEquals(
            listOf("-12.34", "-1234"),
            amounts.map {
                it.lines
                    .first()
                    .amount
                    .toString()
            },
        )
    }

    @Test
    fun `the heading need not be the first row and blank rows are left out`() {
        val strategy = csvStrategy(columns, """[{ "then": { $time, $PAYMENT } }]""")
        val table =
            Table(FileKind.CSV, "a.csv", listOf(listOf("Statement"), emptyList(), columns, listOf("2026-01-02", "", "-5"), listOf("", "")))
        assertEquals(2, strategy.heading(table))
        assertEquals(listOf(setOf(SourceRow(0, 3))), strategy.tableRows(table, 2).map { it.rows })
    }

    @Test
    fun `a file fits a strategy with all its columns and none it does not know`() {
        val strategy = csvStrategy(listOf("A", "B"), "[]")
        val withOptional =
            StrategyJson.read("""{ "name": "O", "recognise": { "kind": "csv", "columns": ["A", "B"], "optional": ["C"] } }""")

        fun table(vararg heading: String) = Table(FileKind.CSV, "a.csv", listOf(heading.toList()))
        assertEquals(listOf(strategy, withOptional), recognise(listOf(strategy, withOptional), table("B", "A")))
        assertEquals(listOf(withOptional), recognise(listOf(strategy, withOptional), table("A", "B", "C")))
        assertEquals(emptyList(), recognise(listOf(strategy, withOptional), table("A", "B", "D")))
    }

    @Test
    fun `a strategy recognises a file by what at least one row says`() {
        val strategy =
            StrategyJson.read(
                """{ "name": "Card", "recognise": { "kind": "csv", "columns": ["Type"], "if": [{ "value": "{Type}", "is": "Card" }] } }""",
            )
        assertTrue(strategy.fits(Table(FileKind.CSV, "a.csv", listOf(listOf("Type"), listOf("Bank"), listOf("Card")))))
        assertTrue(!strategy.fits(Table(FileKind.CSV, "a.csv", listOf(listOf("Type"), listOf("Bank")))))
    }

    @Test
    fun `a file that several strategies fit is left for a person to choose`() =
        runTest {
            val one = csvStrategy(listOf("A"), "[]")
            val reading = readFile(SourceFile("a.csv", "A\n1\n".encodeToByteArray()), NOW, listOf(one, one.copy(name = "Other")))
            assertEquals(FileReading.Several(listOf("Test", "Other")), reading)
        }

    @Test
    fun `the built-in Monzo strategy reads a payment into the chosen account`() =
        runTest {
            val csv =
                """
                Transaction ID,Date,Time,Type,Name,Emoji,Category,Amount,Currency,Local amount,Local currency,Notes and #tags,Address,Receipt,Description,Category split,Money Out,Money In
                tx_1,01/12/2026,09:00:00,Faster payment,Marcus,,Transfers,-25.00,GBP,-25.00,GBP,,,,To Marcus,,,
                """.trimIndent()
            val chosen = AccountRecord(listOf(Fact("Monzo")), emptyList())
            val reading = assertIs<FileReading.Read>(readFile(SourceFile("monzo.csv", csv.encodeToByteArray(), chosen), NOW))
            val batch = reading.file.batch
            assertEquals("Monzo CSV", batch.reading.strategy)
            val record = batch.records.single()
            assertEquals(EventTime.Exact(Instant.parse("2026-12-01T09:00:00Z")), record.time)
            assertEquals(listOf("Monzo" to "-25", "Marcus" to "25"), record.amounts())
            assertEquals(mapOf("Bank's category" to "Transfers", "Transaction type" to "Faster payment"), record.attributes)
        }

    @Test
    fun `a file read with no account chosen when its strategy needs one is unread`() =
        runTest {
            val csv =
                """
                Transaction ID,Date,Time,Type,Name,Amount,Currency,Local currency,Description
                tx_1,01/12/2026,09:00:00,Faster payment,Marcus,-25.00,GBP,GBP,To Marcus
                """.trimIndent()
            val reading = assertIs<FileReading.Read>(readFile(SourceFile("monzo.csv", csv.encodeToByteArray()), NOW))
            assertEquals(
                listOf(Unread(SourceRow(0, 1), "The file doesn't say which account it is for, so one has to be chosen")),
                reading.file.batch.unread,
            )
        }

    private companion object {
        val NOW = Instant.parse("2026-12-19T00:00:00Z")
    }
}

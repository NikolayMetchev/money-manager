package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.integrityProblems
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.AssetRecord
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.ImportBatch
import com.moneymanager.domain.model.ImportLine
import com.moneymanager.domain.model.ImportRecord
import com.moneymanager.domain.model.ImportSubLine
import com.moneymanager.domain.model.LineAccount
import com.moneymanager.domain.model.LineFigure
import com.moneymanager.domain.model.Place
import com.moneymanager.domain.model.Reading
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.Standing
import com.moneymanager.domain.model.StatedFigure
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.observationmatcher.plain
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

class StatedFiguresTest {
    @Test
    fun `the first difference is the opening balance and one mistake is one break`() =
        ledger { database ->
            val rows =
                listOf(
                    row(1, "2026-12-01T10:00:00Z", "10", balance = "110"),
                    row(2, "2026-12-02T10:00:00Z", "-5", balance = "105"),
                    // The statement's running balance shows a movement of 20 that the file leaves out.
                    row(3, "2026-12-03T10:00:00Z", "-5", balance = "120"),
                    row(4, "2026-12-04T10:00:00Z", "1", balance = "121"),
                )
            database.applyRequest(ImportRequest(listOf(batch("Bank", rows)), TIME)).requireSaved()
            val check = database.checkBalances("Bank").single()
            assertEquals("GBP", check.asset)
            assertEquals("100", check.opening?.plain())
            assertEquals(listOf("20"), check.breaks.map { it.change.plain() })
            assertEquals(
                1,
                check.breaks
                    .single()
                    .legs.size,
            )
            assertEquals(listOf("10", "5", "0", "1"), check.points.map { it.ours.plain() })
        }

    @Test
    fun `only whole moments are compared`() =
        ledger { database ->
            val same = "2026-12-01T10:00:00Z"
            // Two payments in one second, whose running balances are in the opposite order to the legs.
            val rows = listOf(row(1, same, "-5", balance = "90"), row(2, same, "-5", balance = "95"))
            database.applyRequest(ImportRequest(listOf(batch("Bank", rows)), TIME)).requireSaved()
            val check = database.checkBalances("Bank").single()
            assertEquals(1, check.points.size)
            assertEquals(
                2,
                check.points
                    .single()
                    .lines.size,
            )
            assertEquals(emptyList(), check.breaks)
        }

    @Test
    fun `a closing balance alone makes no transaction`() =
        ledger { database ->
            val rows =
                listOf(
                    row(1, "2026-12-01T10:00:00Z", "10"),
                    record(2, "2026-12-31", stated = listOf(statedLine(2, "Bank", "10", StatedFigure.Balance()))),
                )
            database.applyRequest(ImportRequest(listOf(batch("Bank", rows)), TIME)).requireSaved()
            assertEquals(
                1,
                database.read.ledgerQueries
                    .matchedRecords()
                    .awaitAsList()
                    .size,
            )
            val check = database.checkBalances("Bank").single()
            assertEquals("0", check.opening?.plain())
            assertEquals(emptyList(), check.breaks)
        }

    @Test
    fun `what a complete list leaves out is zero`() =
        ledger { database ->
            val buy = record(1, "2026-12-01", lines = listOf(line(1, "Exchange", "1", BTC, Standing.Own), line(1, "Seller", "-1", BTC)))
            val sell = record(2, "2026-12-02", lines = listOf(line(2, "Exchange", "-1", BTC, Standing.Own), line(2, "Buyer", "1", BTC)))
            val holdings =
                record(3, "2026-12-03", stated = listOf(statedLine(3, "Exchange", "5", StatedFigure.Balance())), allBalances = true)
            val wrong =
                record(4, "2026-12-04", stated = listOf(statedLine(4, "Exchange", "5", StatedFigure.Balance())), allBalances = true)
            val list = record(5, "2026-12-05", stated = listOf(statedLine(5, "Exchange", "0.5", StatedFigure.Balance(), BTC)))
            database.applyRequest(ImportRequest(listOf(batch("Exchange", listOf(buy, sell, holdings, wrong, list))), TIME)).requireSaved()
            val bitcoin = database.checkBalances("Exchange").single { it.asset == "BTC" }
            assertEquals(listOf("0", "0", "0.5"), bitcoin.points.map { it.stated.plain() })
            assertEquals(listOf("0.5"), bitcoin.breaks.map { it.change.plain() })
            // A zero that no row states still leads to the list that leaves it out.
            assertTrue(bitcoin.points.take(2).all { it.lines.isEmpty() && it.listedBy != null })
        }

    @Test
    fun `a misread balance is corrected like any other line`() =
        ledger { database ->
            val rows = listOf(row(1, "2026-12-01T10:00:00Z", "10", balance = "10"), row(2, "2026-12-02T10:00:00Z", "5", balance = "51"))
            database.applyRequest(ImportRequest(listOf(batch("Bank", rows)), TIME)).requireSaved()
            assertEquals(
                1,
                database
                    .checkBalances("Bank")
                    .single()
                    .breaks.size,
            )
            val misread = database.statedLineWith("51")
            database
                .applyRequest(
                    ImportRequest(time = TIME, decisions = listOf(RequestDecision.CorrectAmounts(mapOf(misread to BigDecimal("15"))))),
                ).requireSaved()
            assertEquals(emptyList(), database.checkBalances("Bank").single().breaks)
        }

    @Test
    fun `a re-import keeps its stated lines`() =
        ledger { database ->
            // A better strategy reads the second row's running balance too.
            val rows = listOf(row(1, "2026-12-01T10:00:00Z", "10", balance = "10"), row(2, "2026-12-02T10:00:00Z", "1"))
            database.applyRequest(ImportRequest(listOf(batch("Bank", rows)), TIME)).requireSaved()
            val before = database.statedLineWith("10")
            val again = listOf(row(1, "2026-12-01T10:00:00Z", "10", balance = "10"), row(2, "2026-12-02T10:00:00Z", "1", balance = "11"))
            database.applyRequest(ImportRequest(listOf(batch("Bank", again)), TIME)).requireSaved()
            assertEquals(before, database.statedLineWith("10"))
            assertEquals(
                2,
                database
                    .checkBalances("Bank")
                    .single()
                    .points.size,
            )
        }

    @Test
    fun `a worth is shown beside what was paid in and never counted`() =
        ledger { database ->
            val rows =
                listOf(
                    row(1, "2026-01-10T10:00:00Z", "40000", account = "Pension"),
                    record(2, "2026-04-05", stated = listOf(statedLine(2, "Pension", "52300", StatedFigure.Worth()))),
                    record(3, "2025-04-05", stated = listOf(statedLine(3, "Pension", "38000", StatedFigure.Worth()))),
                )
            database.applyRequest(ImportRequest(listOf(batch("Pension letters", rows)), TIME)).requireSaved()
            val worth = database.accountWorth("Pension").single()
            assertEquals("52300", worth.newest.worth.plain())
            assertEquals("40000", worth.newest.paidIn.plain())
            assertEquals(listOf("38000"), worth.history.map { it.worth.plain() })
            assertEquals(listOf("0"), worth.history.map { it.paidIn.plain() })
            assertEquals(emptyList(), database.checkBalances("Pension"))
        }

    @Test
    fun `a person can type what a house is worth`() =
        ledger { database ->
            val rows = listOf(row(1, "2026-01-10T10:00:00Z", "300000", account = "House"))
            database.applyRequest(ImportRequest(listOf(batch("Purchase", rows)), TIME)).requireSaved()
            val house = database.house()
            val gbp = database.gbpId()
            val at = Instant.parse("2026-06-01T00:00:00Z")
            database
                .applyRequest(
                    ImportRequest(time = TIME, decisions = listOf(RequestDecision.TypeWorth(house, gbp, BigDecimal("350000"), at))),
                ).requireSaved()
            val worth = database.accountWorth("House").single()
            assertEquals("350000", worth.newest.worth.plain())
            assertEquals(at, worth.newest.time)
            assertEquals("300000", worth.newest.paidIn.plain())
        }

    @Test
    fun `payslip totals agree with their lines and a P60 agrees with the last payslip`() =
        ledger { database ->
            val payslips =
                listOf(payslip(1, "2026-04-30", "20"), payslip(2, "2026-05-31", "40"), payslip(3, "2026-06-30", "60"))
            database.applyRequest(ImportRequest(listOf(batch("Payslips", payslips)), TIME)).requireSaved()
            val check = database.checkTotals(SUBJECT, TAX).single()
            assertEquals(listOf("20", "40", "60"), check.points.map { it.ours.plain() })
            assertEquals(emptyList(), check.problems)

            database.applyRequest(ImportRequest(listOf(batch("P60", listOf(p60()))), TIME)).requireSaved()
            val withP60 = database.checkTotals(SUBJECT, TAX).single()
            assertEquals(emptyList(), withP60.problems)
            assertEquals(emptyList(), withP60.disagreements)
            assertEquals(
                3,
                database.read.ledgerQueries
                    .matchedRecords()
                    .awaitAsList()
                    .size,
            )
        }

    @Test
    fun `a wrong total is one problem where it first appears and a disagreeing P60 is shown`() =
        ledger { database ->
            val payslips =
                listOf(payslip(1, "2026-04-30", "20"), payslip(2, "2026-05-31", "45"), payslip(3, "2026-06-30", "65"))
            database
                .applyRequest(ImportRequest(listOf(batch("Payslips", payslips), batch("P60", listOf(p60()))), TIME))
                .requireSaved()
            val check = database.checkTotals(SUBJECT, TAX).single()
            assertEquals(listOf("45"), check.problems.map { it.stated.plain() })
            assertEquals(listOf(listOf("65", "60")), check.disagreements.map { group -> group.map { it.stated.plain() } })
        }

    @Test
    fun `a figure on no line is added up from the totals of shorter periods`() =
        ledger { database ->
            val months =
                listOf(
                    record(1, "2026-04-30", stated = listOf(total(1, PAY, "100", "2026-04-01", "2026-04-30"))),
                    record(2, "2026-05-31", stated = listOf(total(2, PAY, "100", "2026-05-01", "2026-05-31"))),
                    record(3, "2027-04-05", stated = listOf(total(3, PAY, "210", "2026-04-01", "2026-05-31"))),
                )
            database.applyRequest(ImportRequest(listOf(batch("Taxable pay", months)), TIME)).requireSaved()
            val check = database.checkTotals(SUBJECT, PAY).single()
            assertEquals(listOf("100", "200", "100"), check.points.map { it.ours.plain() })
            assertEquals(listOf("210"), check.problems.map { it.stated.plain() })
        }

    @Test
    fun `parts of a line count towards their own figure`() =
        ledger { database ->
            val overtime = LineFigure(SUBJECT, "Overtime")
            val pay =
                record(
                    1,
                    "2026-04-30",
                    lines =
                        listOf(
                            line(1, "Employer", "-100"),
                            line(1, "Bank", "100", standing = Standing.Own)
                                .copy(
                                    subLines =
                                        listOf(
                                            ImportSubLine("Basic", BigDecimal("70")),
                                            ImportSubLine("Overtime", BigDecimal("30"), listOf(overtime)),
                                        ),
                                ),
                        ),
                    stated = listOf(total(1, overtime.figure, "30", "2026-04-01", "2026-04-30")),
                )
            database.applyRequest(ImportRequest(listOf(batch("Payslips", listOf(pay))), TIME)).requireSaved()
            assertEquals(emptyList(), database.checkTotals(SUBJECT, overtime.figure).single().problems)
        }

    @Test
    fun `what a stated line cannot be is refused`() =
        ledger { database ->
            val exchanged = statedLine(1, "Bank", "1", StatedFigure.Balance()).copy(exchanged = true)
            val backwards = total(1, TAX, "1", "2026-05-01", "2026-04-01")
            val blank = total(1, " ", "1", "2026-04-01", "2026-05-01")
            val noBalance = record(1, "2026-12-01", stated = listOf(statedLine(1, "Bank", "1", StatedFigure.Worth())), allBalances = true)
            for (bad in listOf(
                record(1, "2026-12-01", stated = listOf(exchanged)),
                record(1, "2026-12-01", stated = listOf(backwards)),
                record(1, "2026-12-01", stated = listOf(blank)),
                noBalance,
            )) {
                val problems = database.applyRequest(ImportRequest(listOf(batch("Bad", listOf(bad))), TIME)).problems
                assertTrue(problems.isNotEmpty(), "$bad")
            }
        }

    // Every payslip takes 20 in income tax.
    private fun payslip(
        row: Int,
        date: String,
        taxToDate: String,
    ) = record(
        row,
        date,
        lines =
            listOf(
                line(row, "Payroll", "-20", standing = Standing.Own),
                line(row, "HMRC", "20").copy(figures = listOf(LineFigure(SUBJECT, TAX))),
            ),
        stated = listOf(total(row, TAX, taxToDate, "2026-04-06", date)),
    )

    private fun p60() = record(1, "2027-04-05", stated = listOf(total(1, TAX, "60", "2026-04-06", "2026-06-30")))

    private fun total(
        row: Int,
        figure: String,
        amount: String,
        from: String,
        to: String,
    ) = statedLine(
        row,
        "Payroll",
        amount,
        StatedFigure.Total(LineFigure(SUBJECT, figure), Instant.parse("${from}T00:00:00Z"), Instant.parse("${to}T23:59:59Z")),
    )

    private fun row(
        row: Int,
        at: String,
        amount: String,
        account: String = "Bank",
        balance: String? = null,
    ) = ImportRecord(
        EventTime.Exact(Instant.parse(at)),
        "Movement $row",
        lines =
            listOf(line(row, account, amount, standing = Standing.Own), line(row, "Shop $row", BigDecimal.ZERO - BigDecimal(amount))) +
                listOfNotNull(balance?.let { statedLine(row, account, it, StatedFigure.Balance()) }),
    )

    private fun record(
        row: Int,
        date: String,
        lines: List<ImportLine> = emptyList(),
        stated: List<ImportLine> = emptyList(),
        allBalances: Boolean = false,
    ) = ImportRecord(EventTime.DateOnly(LocalDate.parse(date)), "Record $row", lines = lines + stated, allBalances = allBalances)

    private fun statedLine(
        row: Int,
        account: String,
        amount: String,
        figure: StatedFigure,
        asset: AssetRecord = GBP,
    ) = line(row, account, amount, asset, Standing.Stated(figure))

    private fun line(
        row: Int,
        account: String,
        amount: String,
        asset: AssetRecord = GBP,
        standing: Standing = Standing.Claimed,
    ) = line(row, account, BigDecimal(amount), asset, standing)

    private fun line(
        row: Int,
        account: String,
        amount: BigDecimal,
        asset: AssetRecord = GBP,
        standing: Standing = Standing.Claimed,
    ) = ImportLine(
        standing,
        LineAccount.Reported(AccountRecord(listOf(Fact(account)), emptyList())),
        asset,
        amount,
        setOf(SourceRow(0, row)),
        listOf(Place.Cell(0, row, 0)),
    )

    private fun batch(
        source: String,
        records: List<ImportRecord>,
    ) = FileBatch(
        "$source.csv",
        records.indices.associate { SourceRow(0, it + 1) to listOf(source) },
        ImportBatch(SourceKey(source), producedAt = TIME.time, reading = Reading(source), records = records),
        source.encodeToByteArray(),
    )

    private fun ledger(test: suspend (LedgerDatabase) -> Unit) =
        runTest {
            withInMemoryLedger { database ->
                test(database)
                assertEquals(emptyList(), database.integrityProblems())
            }
        }

    private suspend fun LedgerDatabase.statedLineWith(amount: String): Long =
        read.reconciliationQueries
            .statedAccountFigures()
            .awaitAsList()
            .single { it.amount == amount }
            .id

    private suspend fun LedgerDatabase.house(): Long =
        read.entitiesQueries
            .entitiesOfKind("ACCOUNT")
            .awaitAsList()
            .single { it.name == "House" }
            .id

    private suspend fun LedgerDatabase.gbpId(): Long =
        read.ledgerQueries
            .transactionLegsWithAccounts(
                read.ledgerQueries
                    .matchedRecords()
                    .awaitAsList()
                    .first()
                    .transaction_id,
            ).awaitAsList()
            .firstNotNullOf { it.asset_id }

    private companion object {
        const val SUBJECT = "Acme #1"
        const val TAX = "Income tax"
        const val PAY = "Taxable pay"
        val GBP = AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode("GBP"))))
        val BTC = AssetRecord(identifiers = listOf(Fact(AssetIdentifier.Ticker("BTC"))))
    }
}

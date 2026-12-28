package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.integrityProblems
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.database.writer.write
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.AssetRecord
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.ImportBatch
import com.moneymanager.domain.model.ImportLine
import com.moneymanager.domain.model.ImportRecord
import com.moneymanager.domain.model.LineAccount
import com.moneymanager.domain.model.LineFigure
import com.moneymanager.domain.model.PayPeriod
import com.moneymanager.domain.model.Place
import com.moneymanager.domain.model.Reading
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.Standing
import com.moneymanager.domain.model.StatedFigure
import com.moneymanager.domain.model.TransactionIdentifier
import com.moneymanager.importengineapi.AnswerAccount
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.SavedIdentifier
import com.moneymanager.importengineapi.SourceChange
import com.moneymanager.importengineapi.TypedLine
import com.moneymanager.importengineapi.TypedRecord
import com.moneymanager.importengineapi.TypedTotal
import com.moneymanager.observationmatcher.plain
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class PayTest {
    @Test
    fun `a total of the pay day itself counts the lines of its own payslip`() =
        ledger { database ->
            val tax = total(1, TAX, "20", "2026-04-30", "2026-04-30")
            database.save(request(payslip(1, month(2026, 4), "2026-04-30", stated = listOf(tax))))
            val check = database.checkTotals(SUBJECT, TAX).single()
            assertEquals(listOf("20"), check.points.map { it.ours.plain() })
            assertEquals(emptyList(), check.problems)
        }

    @Test
    fun `two payslips paid on one day keep their own totals apart`() =
        ledger { database ->
            val first = payslip(1, month(2026, 4), "2026-04-30", stated = listOf(total(1, TAX, "20", "2026-04-30", "2026-04-30")))
            val second =
                payslip(2, month(2026, 5), "2026-04-30", tax = "35", stated = listOf(total(2, TAX, "35", "2026-04-30", "2026-04-30")))
            database.save(request(first, second))
            val check = database.checkTotals(SUBJECT, TAX).single()
            assertEquals(listOf("20", "35"), check.points.map { it.ours.plain() })
            assertEquals(emptyList(), check.problems)
        }

    @Test
    fun `a year that we have only half of is not a mistake`() =
        ledger { database ->
            // The first payslip that we have is the third of the year, and its total so far counts the two before it.
            val june = payslip(1, month(2026, 6), "2026-06-30", stated = listOf(toDate(1, TAX, "60", "2026-06-30")))
            val july = payslip(2, month(2026, 7), "2026-07-31", stated = listOf(toDate(2, TAX, "80", "2026-07-31")))
            database.save(request(june, july))
            val check = database.checkTotals(SUBJECT, TAX).single()
            assertEquals(listOf("40"), check.before.map { it.difference.plain() })
            assertEquals(emptyList(), check.problems)
        }

    @Test
    fun `a year counted from its first period starts from nothing`() =
        ledger { database ->
            val april = payslip(1, month(2026, 4), "2026-04-30", stated = listOf(toDate(1, TAX, "60", "2026-04-30")))
            database.save(request(april))
            val check = database.checkTotals(SUBJECT, TAX).single()
            assertEquals(emptyList(), check.before)
            assertEquals(listOf("60"), check.problems.map { it.stated.plain() })
        }

    @Test
    fun `a difference that a missing payslip explains is marked with it`() =
        ledger { database ->
            val april = payslip(1, month(2026, 4), "2026-04-30", stated = listOf(toDate(1, TAX, "20", "2026-04-30")))
            val june = payslip(2, month(2026, 6), "2026-06-30", stated = listOf(toDate(2, TAX, "60", "2026-06-30")))
            val july = payslip(3, month(2026, 7), "2026-07-31", stated = listOf(toDate(3, TAX, "80", "2026-07-31")))
            database.save(request(april, june, july))
            val check = database.checkTotals(SUBJECT, TAX).single()
            assertEquals(emptyList(), check.problems)
            assertEquals(
                listOf(null, LocalDate(2026, 5, 6), null),
                check.points.map { it.missing?.firstDate },
            )
        }

    @Test
    fun `a figure that is only printed as a total so far adds what changed since the payslip before`() =
        ledger { database ->
            val pay =
                listOf(
                    payslip(1, month(2026, 4), "2026-04-30", stated = listOf(toDate(1, NI_PAY, "100", "2026-04-30"))),
                    payslip(2, month(2026, 5), "2026-05-31", stated = listOf(toDate(2, NI_PAY, "210", "2026-05-31"))),
                    payslip(3, month(2026, 6), "2026-06-30", stated = listOf(toDate(3, NI_PAY, "150", "2026-06-30"))),
                )
            database.save(request(*pay.toTypedArray()))
            val check = database.checkTotals(SUBJECT, NI_PAY).single()
            assertEquals(listOf("100", "210", "210"), check.points.map { it.ours.plain() })
            assertEquals(listOf("150"), check.problems.map { it.stated.plain() })
        }

    @Test
    fun `a new tax year starts its totals again`() =
        ledger { database ->
            val march = payslip(1, month(2027, 3), "2027-03-31", stated = listOf(total(1, TAX, "20", "2026-04-06", "2027-03-31")))
            val april = payslip(2, month(2027, 4), "2027-04-30", stated = listOf(total(2, TAX, "20", "2027-04-06", "2027-04-30")))
            database.save(request(march, april))
            val check = database.checkTotals(SUBJECT, TAX).single()
            assertEquals(listOf("20", "20"), check.points.map { it.ours.plain() })
            assertEquals(emptyList(), check.problems)
        }

    @Test
    fun `a yearly summary agrees within a pound and shows a missing payslip as its shortfall`() =
        ledger { database ->
            val april = payslip(1, month(2026, 4), "2026-04-30")
            val may = payslip(2, month(2026, 5), "2026-05-29")
            val rounded = summary(3, TAX, "40.60")
            database.save(request(april, may, rounded))
            assertEquals(emptyList(), database.checkTotals(SUBJECT, TAX).single().problems)

            val july = payslip(1, month(2026, 7), "2026-07-31")
            database.save(
                ImportRequest(
                    listOf(file("more", july, summary(2, GROSS, "-80"))),
                    TIME,
                ),
            )
            val gross = database.checkTotals(SUBJECT, GROSS).single()
            assertEquals(emptyList(), gross.problems)
            assertEquals(listOf(LocalDate(2026, 6, 6)), gross.points.map { it.missing?.firstDate })
        }

    @Test
    fun `a figure printed only so far is checked against a yearly summary`() =
        ledger { database ->
            val april = payslip(1, month(2026, 4), "2026-04-30", stated = listOf(toDate(1, NI_PAY, "100", "2026-04-30")))
            val may = payslip(2, month(2026, 5), "2026-05-29", stated = listOf(toDate(2, NI_PAY, "210", "2026-05-29")))
            database.save(request(april, may, summary(3, NI_PAY, "260")))
            val check = database.checkTotals(SUBJECT, NI_PAY).single()
            assertEquals(listOf("260"), check.problems.map { it.stated.plain() })
            assertEquals(listOf("210"), check.problems.map { it.ours.plain() })
        }

    @Test
    fun `fortnightly pay is no gap across the end of a tax year or after weekly pay`() =
        ledger { database ->
            val next = LocalDate(2027, 4, 6)
            val fortnight = { row: Int, first: LocalDate, year: LocalDate ->
                payslip(row, PayPeriod(first, first.plus(13, DateTimeUnit.DAY), year), first.plus(11, DateTimeUnit.DAY).toString())
            }
            database.save(
                request(
                    weekly(1, 47),
                    weekly(2, 48),
                    fortnight(3, start.plus(49 * 7, DateTimeUnit.DAY), start),
                    fortnight(4, start.plus(51 * 7, DateTimeUnit.DAY), start),
                    fortnight(5, next.plus(7, DateTimeUnit.DAY), next),
                ),
            )
            assertEquals(emptyList(), database.missingPayslips())
        }

    @Test
    fun `each job has its own missing payslips`() =
        ledger { database ->
            val other = payslip(2, month(2026, 5), "2026-05-29")
            database.save(
                request(
                    payslip(1, month(2026, 4), "2026-04-30"),
                    other
                        .copy(
                            lines =
                                other.lines.map {
                                    it.copy(
                                        figures =
                                            it.figures.map { figure ->
                                                figure.copy(subject = "Other #2")
                                            },
                                    )
                                },
                        ),
                    payslip(3, month(2026, 6), "2026-06-30"),
                ),
            )
            assertEquals(listOf(SUBJECT), database.missingPayslips().map { it.subject })
        }

    @Test
    fun `two assets are never added up`() =
        ledger { database ->
            val sterling = payslip(1, month(2026, 4), "2026-04-30", stated = listOf(total(1, TAX, "20", "2026-04-30", "2026-04-30")))
            val dollars =
                payslip(2, month(2026, 5), "2026-05-31", tax = "7", asset = USD)
                    .let { it.copy(lines = it.lines + total(2, TAX, "7", "2026-05-31", "2026-05-31", USD)) }
            database.save(request(sterling, dollars))
            val checks = database.checkTotals(SUBJECT, TAX)
            assertEquals(
                listOf("GBP" to listOf("20"), "USD" to listOf("7")),
                checks.map { it.asset to it.points.map { p -> p.ours.plain() } },
            )
            assertEquals(emptyList(), checks.flatMap { it.problems })
            assertEquals(checks, database.checkAllTotals())
        }

    @Test
    fun `every month that was skipped is missing`() =
        ledger { database ->
            database.save(request(payslip(1, month(2027, 2), "2027-02-26"), payslip(2, month(2027, 5), "2027-05-28")))
            val missing = database.missingPayslips()
            assertEquals(listOf(LocalDate(2027, 3, 6), LocalDate(2027, 4, 6)), missing.map { it.firstDate })
            assertEquals(listOf(LocalDate(2026, 4, 6), LocalDate(2027, 4, 6)), missing.map { it.yearStart })
        }

    @Test
    fun `fortnightly pay is no gap and a skipped fortnight is one`() =
        ledger { database ->
            val rows = listOf(1, 3, 5, 9, 11).mapIndexed { index, week -> weekly(index + 1, week) }
            database.save(request(*rows.toTypedArray()))
            assertEquals(listOf(start.plus(6 * 7, DateTimeUnit.DAY)), database.missingPayslips().map { it.firstDate })
        }

    @Test
    fun `a payslip that doesn't say its period fills the hole that its pay day falls in`() =
        ledger { database ->
            val may = LocalDate(2026, 5, 29)
            database.save(
                request(
                    payslip(1, month(2026, 4), "2026-04-30"),
                    payslip(2, PayPeriod(may, may, start), "2026-05-29"),
                    payslip(3, month(2026, 6), "2026-06-30"),
                ),
            )
            assertEquals(emptyList(), database.missingPayslips())
        }

    @Test
    fun `a person can say that there was no payslip and it stays said when the file is read again`() =
        ledger { database ->
            val rows = arrayOf(payslip(1, month(2026, 4), "2026-04-30"), payslip(2, month(2026, 6), "2026-06-30"))
            database.save(request(*rows))
            val missing = database.missingPayslips().single()
            database.save(
                ImportRequest(
                    time = TIME,
                    decisions = listOf(RequestDecision.NoPayslip(missing.after, missing.firstDate, missing.lastDate)),
                ),
            )
            assertEquals(emptyList(), database.missingPayslips())
            database.save(request(rows[0].copy(description = "April pay"), rows[1]))
            assertEquals(emptyList(), database.missingPayslips())
        }

    @Test
    fun `money from an employer that no payslip explains is listed`() =
        ledger { database ->
            val bonus =
                ImportRecord(
                    EventTime.DateOnly(LocalDate(2026, 5, 10)),
                    "Bonus",
                    lines = listOf(line(2, "Bank", "500", standing = Standing.Own), line(2, "Acme", "-500")),
                )
            val spent =
                ImportRecord(
                    EventTime.DateOnly(LocalDate(2026, 5, 11)),
                    "Lunch",
                    lines = listOf(line(3, "Bank", "-9", standing = Standing.Own), line(3, "Cafe", "9")),
                )
            val pay = payslip(1, month(2026, 4), "2026-04-30")
            database.save(request(pay, bonus, spent))
            val unexplained = database.unexplainedPay()
            assertEquals(listOf(SUBJECT to "500"), unexplained.map { it.subject to it.amount.plain() })
            assertEquals(LocalDate(2026, 5, 10), unexplained.single().date)
        }

    @Test
    fun `a typed payslip can be changed and removed and is one with the file of the same payslip`() =
        ledger { database ->
            val pound = database.newPound()
            val identifier = TransactionIdentifier("Payslip", "Acme 1 2026-04-30")
            val period = month(2026, 4)
            val typed =
                TypedRecord(
                    EventTime.DateOnly(LocalDate(2026, 4, 30)),
                    "Payslip",
                    listOf(
                        TypedLine(AnswerAccount.New("Acme"), pound, BigDecimal("-20")),
                        TypedLine(AnswerAccount.New("HMRC"), pound, BigDecimal("20"), figures = listOf(LineFigure(SUBJECT, TAX))),
                    ),
                    totals =
                        listOf(
                            TypedTotal(
                                AnswerAccount.New("HMRC"),
                                pound,
                                BigDecimal("20"),
                                LineFigure(SUBJECT, TAX),
                                period.yearStart,
                                LocalDate(2026, 4, 30),
                            ),
                        ),
                    identifiers = setOf(identifier),
                    payPeriod = period,
                )
            val key = database.save(ImportRequest(time = TIME, typed = listOf(typed))).typedSources.single()
            assertEquals(emptyList(), database.checkTotals(SUBJECT, TAX).single().problems)
            val record = database.records().single()
            val stated = database.statedLines()

            database.save(ImportRequest(time = TIME, typed = listOf(typed.copy(description = "April", key = key))))
            assertEquals(stated, database.statedLines())

            val file = payslip(1, period, "2026-04-30").copy(identifiers = setOf(identifier))
            database.save(request(file))
            assertEquals(1, database.transactions().size)
            assertEquals(
                2,
                database.read.ledgerQueries
                    .matchedRecords()
                    .awaitAsList()
                    .size,
            )

            database.changeFileSource(key, SourceChange.REMOVE, TIME)
            assertEquals(1, database.transactions().size)
            assertEquals(emptyList(), database.checkTotals(SUBJECT, TAX))
            assertEquals(
                false,
                record in
                    database.read.ledgerQueries
                        .matchedRecords()
                        .awaitAsList()
                        .map { it.record_id },
            )
        }

    @Test
    fun `a typed yearly summary has totals alone`() =
        ledger { database ->
            val pound = database.newPound()
            val total =
                TypedTotal(AnswerAccount.New("Acme"), pound, BigDecimal("240"), LineFigure(SUBJECT, TAX), start, LocalDate(2027, 4, 5))
            val typed = TypedRecord(EventTime.DateOnly(LocalDate(2027, 4, 5)), "P60", emptyList(), totals = listOf(total))
            database.save(ImportRequest(time = TIME, typed = listOf(typed)))
            assertEquals(
                listOf("240"),
                database
                    .checkTotals(SUBJECT, TAX)
                    .single()
                    .points
                    .map { it.stated.plain() },
            )
            assertEquals(emptyList(), database.transactions())
        }

    private fun month(
        year: Int,
        month: Int,
    ): PayPeriod {
        // A month of pay runs from the 6th, as a tax month does.
        val first = LocalDate(year, month, 6)
        val yearStart = LocalDate(if (first >= LocalDate(year, 4, 6)) year else year - 1, 4, 6)
        return PayPeriod(first, first.plus(DatePeriod(months = 1)).minus(1, DateTimeUnit.DAY), yearStart)
    }

    private fun weekly(
        row: Int,
        week: Int,
    ): ImportRecord {
        val first = start.plus((week - 1) * 7, DateTimeUnit.DAY)
        return payslip(row, PayPeriod(first, first.plus(6, DateTimeUnit.DAY), start), first.plus(4, DateTimeUnit.DAY).toString())
    }

    private fun payslip(
        row: Int,
        period: PayPeriod,
        date: String,
        tax: String = "20",
        asset: AssetRecord = GBP,
        stated: List<ImportLine> = emptyList(),
    ) = ImportRecord(
        EventTime.DateOnly(LocalDate.parse(date)),
        "Payslip $row",
        lines =
            listOf(
                line(row, "Acme", "-$tax", asset).copy(figures = listOf(LineFigure(SUBJECT, GROSS))),
                line(row, "HMRC", tax, asset).copy(figures = listOf(LineFigure(SUBJECT, TAX))),
            ) + stated,
        payPeriod = period,
    )

    private fun summary(
        row: Int,
        figure: String,
        amount: String,
    ) = ImportRecord(
        EventTime.DateOnly(LocalDate(2027, 4, 5)),
        "Yearly summary $row",
        lines = listOf(total(row, figure, amount, "2026-04-06", "2027-04-05")),
    )

    private fun toDate(
        row: Int,
        figure: String,
        amount: String,
        date: String,
    ) = total(row, figure, amount, "2026-04-06", date)

    private fun total(
        row: Int,
        figure: String,
        amount: String,
        from: String,
        to: String,
        asset: AssetRecord = GBP,
    ) = line(
        row,
        "HMRC",
        amount,
        asset,
        Standing.Stated(
            StatedFigure.Total(LineFigure(SUBJECT, figure), Instant.parse("${from}T00:00:00Z"), Instant.parse("${to}T00:00:00Z")),
        ),
    )

    private fun line(
        row: Int,
        account: String,
        amount: String,
        asset: AssetRecord = GBP,
        standing: Standing = Standing.Claimed,
    ) = ImportLine(
        standing,
        LineAccount.Reported(AccountRecord(listOf(Fact(account)), emptyList())),
        asset,
        BigDecimal(amount),
        setOf(SourceRow(0, row)),
        listOf(Place.Cell(0, row, 0)),
    )

    private fun request(vararg records: ImportRecord) = ImportRequest(listOf(file("payslips", *records)), TIME)

    private fun file(
        name: String,
        vararg records: ImportRecord,
    ) = FileBatch(
        "$name.csv",
        records.indices.associate { SourceRow(0, it + 1) to listOf(name) },
        ImportBatch(
            SourceKey(name),
            producedAt = TIME.time,
            reading = Reading("Payslips"),
            records = records.toList(),
        ),
        name.encodeToByteArray(),
    )

    private fun ledger(test: suspend (LedgerDatabase) -> Unit) =
        runTest {
            withInMemoryLedger { database ->
                test(database)
                assertEquals(emptyList(), database.integrityProblems())
            }
        }

    private suspend fun LedgerDatabase.newPound(): Long {
        write.entitiesQueries.insertIdentifierType("ASSET", "Currency code", 0)
        val code =
            read.entitiesQueries
                .identifierType("ASSET", "Currency code")
                .awaitAsList()
                .single()
                .id
        return createEntity(EntityKind.ASSET, "GBP", TIME, listOf(SavedIdentifier(code, "GBP")))
    }

    private suspend fun LedgerDatabase.records(): List<Long> =
        read.ledgerQueries
            .matchedRecords()
            .awaitAsList()
            .map { it.record_id }
            .distinct()

    private suspend fun LedgerDatabase.transactions(): List<Long> =
        read.ledgerQueries
            .matchedRecords()
            .awaitAsList()
            .map { it.transaction_id }
            .distinct()

    private suspend fun LedgerDatabase.statedLines(): List<Long> =
        read.reconciliationQueries
            .allStatedTotals()
            .awaitAsList()
            .map { it.record_line_id }

    private companion object {
        const val SUBJECT = "Acme #1"
        const val TAX = "Income tax"
        const val GROSS = "Gross pay"
        const val NI_PAY = "Pay for National Insurance"
        val start = LocalDate(2026, 4, 6)
        val GBP = AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode("GBP"))))
        val USD = AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode("USD"))))
    }
}

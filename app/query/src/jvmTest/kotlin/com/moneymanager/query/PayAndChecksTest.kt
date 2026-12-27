package com.moneymanager.query

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.ImportLine
import com.moneymanager.domain.model.ImportRecord
import com.moneymanager.domain.model.ImportSubLine
import com.moneymanager.domain.model.LineFigure
import com.moneymanager.domain.model.PayPeriod
import com.moneymanager.domain.model.Standing
import com.moneymanager.domain.model.StatedFigure
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Instant

private const val JOB = "Acme #1"
private const val TAX = "Income tax"
private const val OVERTIME = "Overtime"

class PayAndChecksTest {
    private fun total(
        amount: String,
        to: String,
    ): ImportLine =
        line(
            "Payroll",
            amount,
            standing =
                Standing.Stated(
                    StatedFigure.Total(
                        LineFigure(JOB, TAX),
                        Instant.parse("2026-04-06T00:00:00Z"),
                        Instant.parse("${to}T23:59:59Z"),
                    ),
                ),
        )

    private fun payslip(
        date: String,
        taxToDate: String,
    ): ImportRecord {
        val sacks = ImportSubLine("Extra shift", BigDecimal("15"), listOf(LineFigure(JOB, OVERTIME)))
        return record(
            date,
            "Payslip $date",
            line("Employer", "-120"),
            line("HMRC", "20").copy(figures = listOf(LineFigure(JOB, TAX))),
            // Two parts that look the same are both paid.
            line("Bank", "100").copy(subLines = listOf(sacks, sacks, ImportSubLine("Basic", BigDecimal("70")))),
            total(taxToDate, date),
        )
    }

    private fun p60(total: String) = record("2027-04-05", "P60", total(total, "2026-06-30"))

    // May's payslip is missing.
    private val payslips = listOf(payslip("2026-04-30", "20"), payslip("2026-06-30", "40"))

    @Test
    fun `pay shows each payslips figures and has a missing month in its place`() =
        engineLedger { database ->
            database.import(statement("payslips", payslips.map { it.paidFor((it.time as EventTime.DateOnly).date) }))
            val job =
                PayQueries(database)
                    .overview(LocalDate(2027, 1, 1))
                    .jobs
                    .single()
            assertEquals("Acme" to "1", job.employer to job.employee)
            val rows = job.years.single().rows
            assertEquals(listOf("Payslip", "Missing", "Payslip"), rows.map { it::class.simpleName })
            val latest = assertIs<PayRow.Payslip>(rows.first()).payslip
            assertEquals(LocalDate(2026, 6, 30), latest.date)
        }

    private fun ImportRecord.paidFor(day: LocalDate) =
        copy(
            payPeriod =
                PayPeriod(LocalDate(day.year, day.month, 1), LocalDate(day.year, day.month, 30), LocalDate(2026, 4, 1)),
        )

    @Test
    fun `a P60 that agrees shows no problem and one that does not is shown`() {
        for ([stated, wrong] in listOf("40" to false, "55" to true)) {
            engineLedger { database ->
                database.import(statement("payslips", payslips), statement("p60", listOf(p60(stated))))
                val check = CheckQueries(database).totals(JOB, TAX).single()
                assertEquals(if (wrong) 1 else 0, check.disagreements.size, stated)
                assertEquals(wrong, check.problems.isNotEmpty(), stated)
            }
        }
    }

    @Test
    fun `a comparison that agrees and one that does not`() =
        engineLedger { database ->
            database.import(statement("current", listOf(payment("2026-03-01", "Shop", "40"))))
            database.import(
                statement("koinly", listOf(payment("2026-03-01", "Shop", "40"), payment("2026-03-02", "Cafe", "7")), "Koinly"),
            )
            val checks = CheckQueries(database)
            assertEquals(listOf("Koinly"), checks.comparisons())
            val report = checks.comparison("Koinly")
            val linked = report.compared
            assertEquals(2, linked.pairs.count { it.agrees })
            assertEquals(listOf("-7"), linked.onlyTheirs.map { it.amount.toString() })
        }
}

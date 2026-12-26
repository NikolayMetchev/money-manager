package com.moneymanager.core.queries

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.model.ImportLine
import com.moneymanager.core.model.ImportRecord
import com.moneymanager.core.model.ImportSubLine
import com.moneymanager.core.model.LineFigure
import com.moneymanager.core.model.Standing
import com.moneymanager.core.model.StatedFigure
import kotlin.test.Test
import kotlin.test.assertEquals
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
        val sacks = ImportSubLine("Extra shift", BigDecimal("15"), LineFigure(JOB, OVERTIME))
        return record(
            date,
            "Payslip $date",
            line("Employer", "-120"),
            line("HMRC", "20").copy(figure = LineFigure(JOB, TAX)),
            // Two parts that look the same are both paid.
            line("Bank", "100").copy(subLines = listOf(sacks, sacks, ImportSubLine("Basic", BigDecimal("70")))),
            total(taxToDate, date),
        )
    }

    private fun p60(total: String) = record("2027-04-05", "P60", total(total, "2026-06-30"))

    // May's payslip is missing.
    private val payslips = listOf(payslip("2026-04-30", "20"), payslip("2026-06-30", "40"))

    @Test
    fun `pay shows each payslips figures and leaves a missing month out`() =
        engineLedger { database ->
            database.import(statement("payslips", payslips))
            val pay = PayQueries(database).overview()
            assertEquals(listOf("2026-04-30", "2026-06-30"), pay.entries.map { it.date })
            assertEquals(
                listOf("Income tax 20", "Overtime 15", "Overtime 15"),
                pay.entries
                    .first()
                    .figures
                    .map { "${it.figure} ${it.amount.value}" }
                    .sorted(),
            )
            assertEquals(listOf("20", "40"), pay.statedTotals.map { it.amount.value.toString() })
            val figureAsset =
                pay.entries
                    .first()
                    .figures
                    .first()
                    .amount.asset
            assertEquals(
                figureAsset,
                pay.statedTotals
                    .first()
                    .amount.asset,
            )
        }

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

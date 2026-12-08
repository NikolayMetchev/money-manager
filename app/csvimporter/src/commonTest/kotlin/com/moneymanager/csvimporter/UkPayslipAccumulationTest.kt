package com.moneymanager.csvimporter

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.builtin.UkPayslipStrategies
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.CurrencyScaleFactors
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.PayslipLine
import com.moneymanager.domain.model.WellKnownIds
import com.moneymanager.domain.model.csv.CsvColumn
import com.moneymanager.domain.model.csv.CsvColumnId
import com.moneymanager.domain.model.csv.CsvRow
import com.moneymanager.domain.model.csv.PdfTextLine
import com.moneymanager.domain.model.rules.EXCLUDED_ATTRIBUTE_TYPE_NAME
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.uuid.Uuid

/** The running totals (the tax year to date) the UK payslip strategy reads from a payslip. */
class UkPayslipAccumulationTest {
    private val now = Clock.System.now()
    private val strategy = UkPayslipStrategies.buildUkPayslipStrategy(now, CurrencyId(1))

    private val gbp =
        Currency(id = CurrencyId(1), code = "GBP", name = "British Pound", scaleFactor = CurrencyScaleFactors.DEFAULT_SCALE_FACTOR)
    private val payroll = Account(id = AccountId(1), name = "Payroll: ACME WIDGETS LIMITED #4711", openingDate = now)
    private val employer = Account(id = AccountId(2), name = "ACME WIDGETS LIMITED", openingDate = now)
    private val hmrc = Account(id = AccountId(3), name = "HMRC", openingDate = now)

    private fun lines(vararg texts: String) = texts.mapIndexed { index, text -> PdfTextLine(1, index + 1, text) }

    private fun mapRows(vararg texts: String): List<MappingResult> {
        val staged = PdfRowAssembler(checkNotNull(strategy.config.pdfLines)).assemble(lines(*texts))
        val columns = staged.headers.mapIndexed { index, name -> CsvColumn(CsvColumnId(Uuid.random()), index, name) }
        val mapper =
            TransferMapper(
                strategy = strategy,
                columns = columns,
                existingAccounts = listOf(payroll, employer, hmrc).associateBy { it.name },
                existingCurrencies = mapOf(gbp.id to gbp),
                existingCurrenciesByCode = mapOf(gbp.code to gbp),
            )
        return staged.rows
            .mapIndexed { index, values -> mapper.mapRow(CsvRow(index + 1L, values)) }
            .filterNot { it is MappingResult.Skipped }
    }

    private fun map(vararg texts: String): List<MappingResult.Success> =
        mapRows(*texts).map { assertIs<MappingResult.Success>(it, "mapping failed: $it") }

    private fun MappingResult.Success.attribute(name: String) = attributes.toMap()[name]

    private fun MappingResult.Success.line() = attribute(WellKnownIds.PAYSLIP_LINE_ATTR_TYPE_NAME)?.let(PayslipLine::of)

    private fun gbp(amount: String) = Money.fromDisplayValue(BigDecimal(amount), gbp)

    private val header2024 =
        arrayOf(
            "PRIVATE & CONFIDENTIAL",
            "4711                                        Ms Jane DOE                       Pay Day   28/06/2024",
            "ACME WIDGETS LIMITED            Tax Week 12             ACME WIDGETS LIMITED",
            "Earnings                    Units          Rate      Amount      Deductions                   Amount",
        )

    @Test
    fun `expenses paid with the salary are a reimbursement and not an earning`() {
        val rows =
            map(
                *header2024,
                "Salary                                       145,000.0000         5,576.92   Tax (Code K1365 W1)       2,089.69",
                "General Expenses                                                  237.21   NI (Category A)             212.28",
                "Total                                  Earnings          5,535.28     Total      Deductions          2,301.97",
                "Amount Paid                 3,233.31",
            )
        val expenses = rows.single { it.transfer.description == "General Expenses" }
        assertEquals(PayslipLine.REIMBURSEMENT, expenses.line())
        assertEquals("breakdown", expenses.attribute(EXCLUDED_ATTRIBUTE_TYPE_NAME))
        assertEquals(PayslipLine.EARNING, rows.single { it.transfer.description == "Salary" }.line())
    }

    @Test
    fun `Paxos taxable pay in the running totals is the accumulated gross taxable`() {
        val rows =
            map(
                "1258                                        Mr Nikolay METCHEV                       Pay Day   30/05/2025",
                "PAXOS TECHNOLOGY LIMITED             Tax Month 2                 Paxos Technology Ltd GB01",
                "Earnings                    Units          Rate      Amount      Deductions                   Amount",
                "Salary                                       151,020.0000        12,585.00   NI (Category A)                             406.61",
                "Total                                  Earnings        11,955.75     Total      Deductions         5,002.91",
                "Running Totals                                               Amount Paid",
                "Tax Year to Date                                    Accumulations             Earnings                   11,955.75",
                "Gross Pay                    24,158.50       ER-Royal London Employer            1,271.50   Deductions                  5,002.91",
                "Taxable Pay                 25,258.26       SS-Royal London Employee            1,271.50",
                "Net Pay                     6,952.84",
                "Tax                           9,303.30",
                "B/forward",
                "This Employment",
                "Gross Pay                     24,158.50",
                "Amount Paid                 6,952.84",
                "Taxable Pay                   25,258.26",
                "Tax                           9,303.30                                                  C/forward",
                "Employee's NI                    818.16                                                    Employer's Contributions",
                "Employer's NI                   3,498.67",
                "Taxable Pay",
            )
        val accumulated = rows.filter { it.line()?.accumulation == true }
        assertEquals(
            listOf(
                "Year to date Gross Pay" to "24158.5",
                "Year to date ER-Royal London Employer" to "1271.5",
                "Year to date Taxable Pay" to "25258.26",
                "Year to date SS-Royal London Employee" to "1271.5",
                "Year to date Tax" to "9303.3",
                "Year to date Employee's NI" to "818.16",
                "Year to date Employer's NI" to "3498.67",
            ),
            accumulated.map {
                it.transfer.description to
                    it.transfer.amount
                        .toDisplayValue()
                        .toString()
            },
        )
        assertEquals(
            listOf(
                PayslipLine.ACCUMULATED_GROSS,
                PayslipLine.ACCUMULATED_EMPLOYER_CONTRIBUTION,
                PayslipLine.ACCUMULATED_GROSS_TAXABLE,
                PayslipLine.ACCUMULATED_DEDUCTION,
                PayslipLine.ACCUMULATED_DEDUCTION,
                PayslipLine.ACCUMULATED_DEDUCTION,
                PayslipLine.ACCUMULATED_EMPLOYER_CONTRIBUTION,
            ),
            accumulated.map { it.line() },
        )
        accumulated.forEach { assertEquals("year to date", it.attribute(EXCLUDED_ATTRIBUTE_TYPE_NAME)) }
        // The "Net Pay" printed among the running totals is this payslip's own (it is the same every month), so it books
        // nothing: the net pay is the one amount paid, which the bank's record is matched to.
        assertEquals(gbp("6952.84"), rows.single { it.line() == PayslipLine.NET }.transfer.amount)
        assertTrue(rows.none { it.transfer.description == "Year to date Net Pay" })
    }

    @Test
    fun `the taxable pay is the same line whether it is called Gross Taxable or Taxable Pay`() {
        val rows =
            map(
                *header2024,
                "Salary                                       52,000.0000         1,000.00",
                "Taxable Pay                                                       1,010.00",
                "Total                                  Earnings        1,000.00     Total      Deductions         0.00",
                "Amount Paid                 1,000.00",
            )
        assertEquals(gbp("1010.00"), rows.single { it.line() == PayslipLine.GROSS_TAXABLE }.transfer.amount)
    }

    @Test
    fun `BlueCove summary to date taxable pay is the accumulation and its own taxable pay stays explicit`() {
        val rows =
            map(
                "Widget Works Limited",
                "Doe Jane                Emp No: 37        NI No :XX000000X     NI Rate: A  Tax Code:1250L",
                "Month No : 5                    Department:         Engineering           Payroll Date:  23/08/2019",
                "Payments           Qty   Rate  Amount            Deductions                  Summary this Month",
                "Salary                          8333.33",
                "Gross Taxable           7995.99",
                "Mobile Phone Gross U                                                       PAYE Tax              2157.80",
                "17.15",
                "NIC                    489.10",
                "Total Payments          7933.81",
                "Total Deductions         2646.90",
                "Net Pay                5286.91",
                "Summary To-date",
                "Gross Taxable          40390.66",
                "Other Payments                    -62.18",
                "PAYE Tax             10946.20",
                "NIC                   2453.83",
            )
        assertEquals(gbp("7995.99"), rows.single { it.line() == PayslipLine.GROSS_TAXABLE }.transfer.amount)
        assertEquals(
            listOf(
                PayslipLine.ACCUMULATED_GROSS_TAXABLE to gbp("40390.66"),
                PayslipLine.ACCUMULATED_DEDUCTION to gbp("10946.20"),
                PayslipLine.ACCUMULATED_DEDUCTION to gbp("2453.83"),
            ),
            rows.filter { it.line()?.accumulation == true }.map { it.line() to it.transfer.amount },
        )
    }

    @Test
    fun `typed taxable pay and its running total are read back`() {
        val lines =
            UkPayslipStrategies.manualPayslipLines(
                UkPayslipStrategies.ManualPayslip(
                    employer = "Acme Widgets Limited",
                    employeeNumber = "4711",
                    payDate = LocalDate(2024, 6, 28),
                    periodKind = "Month",
                    periodNumber = 3,
                    earnings = listOf(UkPayslipStrategies.ManualItem("Salary", BigDecimal("1000.00"))),
                    deductions = emptyList(),
                    grossTaxable = BigDecimal("1010.00"),
                    accumulations =
                        listOf(
                            UkPayslipStrategies.ManualItem("Taxable Pay", BigDecimal("3030.00")),
                            UkPayslipStrategies.ManualItem("Tax", BigDecimal("500.00")),
                        ),
                ),
            )
        val rows = map(*lines.toTypedArray())
        assertEquals(gbp("1010.00"), rows.single { it.line() == PayslipLine.GROSS_TAXABLE }.transfer.amount)
        assertEquals(gbp("3030.00"), rows.single { it.line() == PayslipLine.ACCUMULATED_GROSS_TAXABLE }.transfer.amount)
    }
}

package com.moneymanager.csvimporter

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.builtin.UkPayslipStrategies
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
import com.moneymanager.domain.model.csvstrategy.PdfLineConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.uuid.Uuid

/**
 * The UK payslip strategy over the layout whose header reads `Ref.  Employee Name  Process Date  N.I. Number`: no totals
 * row, the net pay a bare amount above a bare `Net Pay`, and the period named by `Tax Period` and `Payment Period`.
 */
class UkPayslipProcessDateLayoutTest {
    private val strategy = UkPayslipStrategies.buildUkPayslipStrategy(Clock.System.now(), CurrencyId(1))
    private val gbp =
        Currency(id = CurrencyId(1), code = "GBP", name = "British Pound", scaleFactor = CurrencyScaleFactors.DEFAULT_SCALE_FACTOR)

    private fun lines(texts: List<String>) = texts.mapIndexed { index, text -> PdfTextLine(1, index + 1, text) }

    private fun map(texts: List<String>): List<MappingResult.Success> {
        val staged = PdfRowAssembler(checkNotNull(strategy.config.pdfLines)).assemble(lines(texts))
        val columns = staged.headers.mapIndexed { index, name -> CsvColumn(CsvColumnId(Uuid.random()), index, name) }
        val mapper =
            TransferMapper(
                strategy = strategy,
                columns = columns,
                existingAccounts = emptyMap(),
                existingCurrencies = mapOf(gbp.id to gbp),
                existingCurrenciesByCode = mapOf(gbp.code to gbp),
            )
        return staged.rows
            .mapIndexed { index, values -> mapper.mapRow(CsvRow(index + 1L, values)) }
            .filterNot { it is MappingResult.Skipped }
            .map { assertIs<MappingResult.Success>(it, "mapping failed: $it") }
    }

    private fun MappingResult.Success.line() = attributes.toMap()[WellKnownIds.PAYSLIP_LINE_ATTR_TYPE_NAME]?.let(PayslipLine::of)

    private fun gbp(amount: String) = Money.fromDisplayValue(BigDecimal(amount), gbp)

    private val standard =
        listOf(
            "Ref.         Employee Name                                           Process Date          N.I. Number",
            "7        Mr. John Smith                               26/01/2018                      QQ123456C",
            "Rate          Amount          Deductions                           Amount",
            "Payments                    Units",
            "Salary                       1.00     3000.0000         3000.00      PAYE Tax                          400.00",
            "National Insurance                   300.00",
            "Pension                               80.00",
            "This Period                            Year To date",
            "Initech Limited",
            "Total Gross Pay TD          27000.00",
            "Total Gross Pay           3000.00",
            "Gross for Tax TD           26280.00",
            "Gross for Tax             2920.00",
            "Tax Period       10",
            "Tax Paid TD                4000.00",
            "Earnings for NI            3000.00",
            "Tax Code        1150L",
            "Employer NI                350.00",
            "Earnings for NI TD          27000.00",
            "Department       0",
            "National Insurance TD         2700.00",
            "Er Pension                  60.00",
            "Payment Method  BACS",
            "Ee Pension TD",
            "720.00",
            "Payment Period   Monthly",
            "Employer NI TD             3150.00",
            "Er Pension TD               540.00",
            "2220.00",
            "Net Pay",
        )

    // An older print of it: the period's figures and the year to date share lines, and a label can be split from its figure.
    private val sideBySide =
        listOf(
            "Ref.         Employee Name                                          Process Date          N.I. Number",
            "7        Mr. John Smith                               28/03/2017                 QQ123456C",
            "Rate         Amount          Deductions                          Amount",
            "Payments                    Units",
            "Salary                     1.00      3000.0000       3000.00      PAYE Tax                           0.00",
            "National Insurance                 279.36",
            "This Period                           Year To date",
            "Initech Limited",
            "Total Gross Pay           3000.00   Total Gross Pay TD         9000.00",
            "Gross for Tax             3000.00   Gross for Tax TD           9000.00",
            "Tax Period:        12",
            "Earnings for NI            2998.00   Tax paid TD                  0.00",
            "Tax Code:         1100L",
            "Employer NI               320.71   Earnings For NI TD",
            "8994.00",
            "Department:",
            "National Insurance           838.08",
            "TD",
            "Payment Method:  BACS",
            "Employer NI TD             962.13",
            "Payment Period:   Monthly",
            "2720.64",
            "Net Pay",
        )

    @Test
    fun `the process date header selects the payslip strategy`() {
        val columns = PdfLineConfig.BASE_COLUMNS.withIndex().associate { [index, name] -> name to index }
        val rows = standard.mapIndexed { index, text -> CsvRow(index + 1L, listOf("1", "${index + 1}", text)) }
        assertTrue(strategy.contentScore(rows, columns) > 0)
    }

    @Test
    fun `a payslip with units and no totals row books its gross pay deductions contributions and net pay`() {
        val rows = map(standard).filterNot { it.line()?.accumulation == true }
        assertEquals(
            listOf(
                "Salary",
                "PAYE Tax",
                "National Insurance",
                "Pension",
                "Gross pay",
                "Gross taxable",
                "Employer NI",
                "Employer Pension",
                "Net pay",
            ),
            rows.map { it.transfer.description },
        )
        assertEquals(
            listOf(
                PayslipLine.EARNING,
                PayslipLine.DEDUCTION,
                PayslipLine.DEDUCTION,
                PayslipLine.DEDUCTION,
                PayslipLine.GROSS,
                PayslipLine.GROSS_TAXABLE,
                PayslipLine.EMPLOYER_CONTRIBUTION,
                PayslipLine.EMPLOYER_CONTRIBUTION,
                PayslipLine.NET,
            ),
            rows.map { it.line() },
        )
        assertEquals(
            listOf("3000.00", "400.00", "300.00", "80.00", "3000.00", "2920.00", "350.00", "60.00", "2220.00").map(::gbp),
            rows.map { it.transfer.amount },
        )
        rows.forEach {
            assertEquals("Initech Limited #7", it.attributes.toMap()[WellKnownIds.PAYSLIP_ATTR_TYPE_NAME])
            assertEquals("Month 10", it.attributes.toMap()[WellKnownIds.PAYSLIP_PERIOD_ATTR_TYPE_NAME])
        }
    }

    @Test
    fun `the year to date figures are the running totals`() {
        val totals = map(standard).filter { it.line()?.accumulation == true }
        assertEquals(
            listOf(
                "Year to date Gross Pay" to gbp("27000.00"),
                "Year to date Taxable Pay" to gbp("26280.00"),
                "Year to date Tax" to gbp("4000.00"),
                "Year to date Employee's NI" to gbp("2700.00"),
                "Year to date Employer's NI" to gbp("3150.00"),
                "Year to date Employer Pension" to gbp("540.00"),
            ),
            totals.map { it.transfer.description to it.transfer.amount },
        )
    }

    @Test
    fun `figures beside the year to date and a split label still book the payslip`() {
        val rows = map(sideBySide).filterNot { it.line()?.accumulation == true }
        assertEquals(
            listOf("Salary", "PAYE Tax", "National Insurance", "Gross pay", "Gross taxable", "Employer NI", "Net pay"),
            rows.map { it.transfer.description },
        )
        assertEquals(
            listOf("3000.00", "0.00", "279.36", "3000.00", "3000.00", "320.71", "2720.64").map(::gbp),
            rows.map { it.transfer.amount },
        )
        val totals = map(sideBySide).filter { it.line()?.accumulation == true }
        assertEquals(gbp("838.08"), totals.single { it.transfer.description == "Year to date Employee's NI" }.transfer.amount)
        rows.forEach { assertEquals("Month 12", it.attributes.toMap()[WellKnownIds.PAYSLIP_PERIOD_ATTR_TYPE_NAME]) }
    }
}

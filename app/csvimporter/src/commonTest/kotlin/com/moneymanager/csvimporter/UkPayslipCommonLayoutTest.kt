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
import com.moneymanager.domain.model.csvstrategy.PdfLineConfig
import com.moneymanager.domain.model.rules.EXCLUDED_ATTRIBUTE_TYPE_NAME
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.TransitionHandler
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Clock
import kotlin.uuid.Uuid

/**
 * The UK payslip strategy over layouts no rule names: a payment advice whose items each have a `This Period` and a
 * `To Date` column, and a payslip that prints its date as `21DEC12` and has no totals row.
 */
class UkPayslipCommonLayoutTest {
    private val now = Clock.System.now()
    private val strategy = UkPayslipStrategies.buildUkPayslipStrategy(now, CurrencyId(1))
    private val gbp =
        Currency(id = CurrencyId(1), code = "GBP", name = "British Pound", scaleFactor = CurrencyScaleFactors.DEFAULT_SCALE_FACTOR)
    private val payroll = Account(id = AccountId(1), name = "Payroll: ACME #4711", openingDate = now)
    private val employer = Account(id = AccountId(2), name = "ACME", openingDate = now)
    private val hmrc = Account(id = AccountId(3), name = "HMRC", openingDate = now)
    private val investmentsPayroll = Account(id = AccountId(4), name = "Payroll: ACME INVESTMENTS LTD #4711", openingDate = now)

    private fun lines(texts: List<String>) = texts.mapIndexed { index, text -> PdfTextLine(1, index + 1, text) }

    private fun map(texts: List<String>): List<MappingResult.Success> {
        val staged = PdfRowAssembler(checkNotNull(strategy.config.pdfLines)).assemble(lines(texts))
        val columns = staged.headers.mapIndexed { index, name -> CsvColumn(CsvColumnId(Uuid.random()), index, name) }
        val mapper =
            TransferMapper(
                strategy = strategy,
                columns = columns,
                existingAccounts = listOf(payroll, employer, hmrc, investmentsPayroll).associateBy { it.name },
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

    private fun score(texts: List<String>): Int {
        val columns = PdfLineConfig.BASE_COLUMNS.withIndex().associate { [index, name] -> name to index }
        return strategy.contentScore(texts.mapIndexed { index, text -> CsvRow(index + 1L, listOf("1", "${index + 1}", text)) }, columns)
    }

    private val paymentAdvice =
        listOf(
            "AB1C2    ACME",
            "DEPARTMENT: 0001 DEFAULT",
            "MR J SMITH",
            "1 HIGH STREET",
            "Pay Group ACME                                                     Payment Advice 24/10/14",
            "Personal Information                                 Statutory Details    This Period      To Date",
            "Employee No.                  004711                    Taxable Pay              4500.00      31500.00",
            "Income Tax                1100.00       7700.00",
            "Name                        MR J SMITH                Employers NIC             600.00       4200.00",
            "Tax Code                      1000L",
            "National Insurance No.        QQ123456C                 Other Information   This Period      To Date",
            "N.I. Category                  A                        Employers Pens                 .00        900.00",
            "Tax Period                     07                       Previous Gross",
            "Pay Item         Units          Rate    This Period   To Date     Deduction Item    This Period      To Date",
            "SALARY                                         5000.00    35000.00  TAX                    1100.00         7700.00",
            "SALARY ADJUST                                   500.00-     500.00-  N.I.                     400.00         2800.00",
            "BONUS                                           300.00      300.00  RET PLAN                                 1500.00",
            "HOLIDAY DAYS             2.000   150.00000     300.00-     300.00-  PEN ADJUST                                100.00-",
            "OTHERS                                                   12000.00",
            "PAYMENT TOTAL   4500.00    46500.00    DEDUCTION TOTAL    1500.00        10500.00",
            "MESSAGE:-",
            "Pay Method     NET PAY",
            "BANK          3000.00",
        )

    @Test
    fun `a payment advice is recognised as a payslip`() {
        assertEquals(3, score(paymentAdvice))
    }

    @Test
    fun `a payment advice books this period's items and leaves out those with only a year to date`() {
        val rows = map(paymentAdvice).filterNot { it.line()?.accumulation == true }
        assertEquals(
            listOf(
                "SALARY" to PayslipLine.EARNING,
                "TAX" to PayslipLine.DEDUCTION,
                "SALARY ADJUST" to PayslipLine.EARNING,
                "N.I." to PayslipLine.DEDUCTION,
                "BONUS" to PayslipLine.EARNING,
                "HOLIDAY DAYS" to PayslipLine.EARNING,
                "Gross pay" to PayslipLine.GROSS,
                "Net pay" to PayslipLine.NET,
                "Gross taxable" to PayslipLine.GROSS_TAXABLE,
                "Employer NI" to PayslipLine.EMPLOYER_CONTRIBUTION,
            ),
            rows.map { it.transfer.description to it.line() },
        )
        assertEquals(
            listOf("5000.00", "1100.00", "500.00", "400.00", "300.00", "300.00", "4500.00", "3000.00", "4500.00", "600.00").map(::gbp),
            rows.map { it.transfer.amount },
        )
        rows.forEach {
            assertEquals("ACME #4711", it.attributes.toMap()[WellKnownIds.PAYSLIP_ATTR_TYPE_NAME])
            assertEquals("Month 7", it.attributes.toMap()[WellKnownIds.PAYSLIP_PERIOD_ATTR_TYPE_NAME])
            assertEquals(
                LocalDateTime(2014, 10, 24, 12, 0)
                    .toInstant(TimeZoneContext.System.get("Europe/London"), TransitionHandler.USE_OFFSET_BEFORE),
                it.transfer.timestamp,
            )
        }
        val byDescription = rows.associateBy { it.transfer.description }
        // An amount printed with a trailing minus goes back to the employer.
        assertEquals(
            payroll.id to employer.id,
            byDescription.getValue("SALARY ADJUST").transfer.let { it.sourceAccountId to it.targetAccountId },
        )
        assertEquals(employer.id to payroll.id, byDescription.getValue("SALARY").transfer.let { it.sourceAccountId to it.targetAccountId })
        assertEquals(hmrc.id, byDescription.getValue("TAX").transfer.targetAccountId)
        assertEquals(hmrc.id, byDescription.getValue("N.I.").transfer.targetAccountId)
        assertEquals(
            employer.id to hmrc.id,
            byDescription.getValue("Employer NI").transfer.let { it.sourceAccountId to it.targetAccountId },
        )
    }

    @Test
    fun `a payment advice's year to date figures are its running totals`() {
        val totals = map(paymentAdvice).filter { it.line()?.accumulation == true }
        assertEquals(
            listOf(
                "Year to date Gross Pay" to gbp("46500.00"),
                "Year to date Taxable Pay" to gbp("31500.00"),
                "Year to date Tax" to gbp("7700.00"),
                "Year to date Employer's NI" to gbp("4200.00"),
                "Year to date Employer Pension" to gbp("900.00"),
            ),
            totals.map { it.transfer.description to it.transfer.amount },
        )
    }

    @Test
    fun `an item with units and a rate books its period figure and a leading minus goes back to the employer`() {
        val advice =
            paymentAdvice.map {
                when {
                    it.startsWith("BONUS") -> {
                        "BONUS                    2.00          150.00    300.00      300.00"
                    }

                    it.startsWith("SALARY ADJUST") -> {
                        "SALARY ADJUST                                  -500.00     -500.00  N.I.                     400.00         2800.00"
                    }

                    else -> {
                        it
                    }
                }
            }
        val rows = map(advice).associateBy { it.transfer.description }
        assertEquals(gbp("300.00"), rows.getValue("BONUS").transfer.amount)
        assertEquals(gbp("400.00"), rows.getValue("N.I.").transfer.amount)
        // Like a trailing minus, a leading one goes back to the employer.
        val adjust = rows.getValue("SALARY ADJUST").transfer
        assertEquals(gbp("500.00"), adjust.amount)
        assertEquals(payroll.id to employer.id, adjust.sourceAccountId to adjust.targetAccountId)
    }

    private val noTotals =
        listOf(
            "{ACME INVESTMENTS LTD                        Tax Period:    09               Name:   MR J SMITH",
            "ACME INVESTMENTS LTD                   Date:          21DEC12         Number:            0004711",
            "Payments                                             Amount                Deductions           Amount",
            "SALARY                                               5000.00                NIAEE                 400.00",
            "TAX                   1100.00",
            "RET PLAN              250.00",
            "NET PAY",
            "3250.00",
            "Tax Code: 1000L",
            "TOTAL TAXABLE         4750.00       42750.00",
            "PENSION FUND                          2250.00",
        )

    @Test
    fun `a payslip without a totals row ends its items at the tax code`() {
        assertEquals(2, score(noTotals))
        val rows = map(noTotals)
        assertEquals(
            listOf(
                "SALARY" to gbp("5000.00"),
                "NIAEE" to gbp("400.00"),
                "TAX" to gbp("1100.00"),
                "RET PLAN" to gbp("250.00"),
                "Net pay" to gbp("3250.00"),
            ),
            rows.map { it.transfer.description to it.transfer.amount },
        )
        assertEquals(
            listOf(PayslipLine.EARNING, PayslipLine.DEDUCTION, PayslipLine.DEDUCTION, PayslipLine.DEDUCTION, PayslipLine.NET),
            rows.map { it.line() },
        )
        assertEquals(listOf(hmrc.id, hmrc.id), rows.drop(1).take(2).map { it.transfer.targetAccountId })
        // No gross total funds the payroll, so the earnings do: they are counted, paid in by the employer.
        val salary = rows.first()
        assertNull(salary.attributes.toMap()[EXCLUDED_ATTRIBUTE_TYPE_NAME])
        assertEquals(investmentsPayroll.id, salary.transfer.targetAccountId)
        rows.forEach {
            assertEquals("ACME INVESTMENTS LTD #4711", it.attributes.toMap()[WellKnownIds.PAYSLIP_ATTR_TYPE_NAME])
            assertEquals("Month 9", it.attributes.toMap()[WellKnownIds.PAYSLIP_PERIOD_ATTR_TYPE_NAME])
            assertEquals(
                LocalDateTime(2012, 12, 21, 12, 0)
                    .toInstant(TimeZoneContext.System.get("Europe/London"), TransitionHandler.USE_OFFSET_BEFORE),
                it.transfer.timestamp,
            )
        }
    }
}

package com.moneymanager.csvimporter

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.builtin.UkP60Strategies
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.CurrencyScaleFactors
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.P60Line
import com.moneymanager.domain.model.WellKnownIds
import com.moneymanager.domain.model.csv.CsvColumn
import com.moneymanager.domain.model.csv.CsvColumnId
import com.moneymanager.domain.model.csv.CsvRow
import com.moneymanager.domain.model.csv.PdfTextLine
import com.moneymanager.domain.model.rules.EXCLUDED_ATTRIBUTE_TYPE_NAME
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Clock
import kotlin.uuid.Uuid

/** The built-in UK P60 strategy (`UkP60Strategies.buildUkP60Strategy`) over the lines pdfium reads from an eP60. */
class UkP60MapperTest {
    private val now = Clock.System.now()
    private val strategy = UkP60Strategies.buildUkP60Strategy(now, CurrencyId(1))

    private val gbp =
        Currency(id = CurrencyId(1), code = "GBP", name = "British Pound", scaleFactor = CurrencyScaleFactors.DEFAULT_SCALE_FACTOR)
    private val payroll = Account(id = AccountId(1), name = "Payroll: ACME WIDGETS LIMITED #4711", openingDate = now)
    private val employer = Account(id = AccountId(2), name = "ACME WIDGETS LIMITED", openingDate = now)
    private val hmrc = Account(id = AccountId(3), name = "HMRC", openingDate = now)

    private fun map(vararg texts: String): List<MappingResult.Success> {
        val lines = texts.mapIndexed { index, text -> PdfTextLine(1, index + 1, text) }
        val staged = PdfRowAssembler(checkNotNull(strategy.config.pdfLines)).assemble(lines)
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
            .map { assertIs<MappingResult.Success>(it, "mapping failed: $it") }
    }

    private fun MappingResult.Success.attribute(name: String) = attributes.toMap()[name]

    private fun MappingResult.Success.line() = attribute(WellKnownIds.P60_LINE_ATTR_TYPE_NAME)?.let(P60Line::of)

    private fun gbp(amount: String) = Money.fromDisplayValue(BigDecimal(amount), gbp)

    // The lines pdfium reads from an eP60, as `mm pdf-lines` prints them (names and addresses replaced).
    private val ep60 =
        arrayOf(
            "4711",
            "Mr Jane DOE",
            "This is a printed copy of an eP60",
            "P60 End of Year Certificate  2024-25",
            "Tax Year to 5 April 2025",
            "Employer’s name and address",
            "PayAsYouEarn",
            "ACME WIDGETS LIMITED",
            "1 High Street",
            "Employer PAYE Reference",
            "120/AB12345",
            "National Insurance Number          Employee Works/Payroll Number",
            "QQ 12 34 56 C                   4711/A0K1",
            "NIC       Earnings at the LEL     Earnings above         Earnings above the     Employee's",
            "A                  6396                6000              36000           4500.25                 Statutory Paternity",
            "Pay                             Tax deducted                       Student Loan deductions",
            "Postgraduate Loan deductions",
            "should be used for your tax return if you get one)                    90000.00                28000.50",
            "Total for year                                                90000.00                 28000.50",
            "Final Tax Code                                                   1257L",
            "Do not destroy                                                P60(2025)eADP(Substitute)",
        )

    @Test
    fun `a P60 books its pay in and its tax and National Insurance out of the payroll account`() {
        val rows = map(*ep60)
        assertEquals(setOf(P60Line.PAY, P60Line.TAX, P60Line.NATIONAL_INSURANCE), rows.mapNotNull { it.line() }.toSet())
        assertEquals(3, rows.size)
        val byLine = rows.associateBy { it.line() }

        val pay = byLine.getValue(P60Line.PAY)
        assertEquals(employer.id to payroll.id, pay.transfer.sourceAccountId to pay.transfer.targetAccountId)
        assertEquals(gbp("90000.00"), pay.transfer.amount)
        assertEquals(
            LocalDate(2025, 4, 5),
            pay.transfer.timestamp
                .toLocalDateTime(TimeZone.of("Europe/London"))
                .date,
        )

        val tax = byLine.getValue(P60Line.TAX)
        assertEquals(payroll.id to hmrc.id, tax.transfer.sourceAccountId to tax.transfer.targetAccountId)
        assertEquals(gbp("28000.50"), tax.transfer.amount)

        val ni = byLine.getValue(P60Line.NATIONAL_INSURANCE)
        assertEquals(payroll.id to hmrc.id, ni.transfer.sourceAccountId to ni.transfer.targetAccountId)
        assertEquals(gbp("4500.25"), ni.transfer.amount)
    }

    @Test
    fun `every figure is excluded and carries the employment and tax year`() {
        val rows = map(*ep60)
        rows.forEach { row ->
            assertNotNull(row.attribute(EXCLUDED_ATTRIBUTE_TYPE_NAME), "excluded: ${row.transfer.description}")
            assertEquals("ACME WIDGETS LIMITED #4711", row.attribute(WellKnownIds.P60_ATTR_TYPE_NAME))
            assertEquals("2024", row.attribute(WellKnownIds.P60_TAX_YEAR_ATTR_TYPE_NAME))
            assertEquals("1257L", row.attribute(WellKnownIds.P60_TAX_CODE_ATTR_TYPE_NAME))
            assertEquals("A", row.attribute(WellKnownIds.P60_NI_LETTER_ATTR_TYPE_NAME))
            assertEquals("6396/6000/36000", row.attribute(WellKnownIds.P60_NI_BANDS_ATTR_TYPE_NAME))
        }
    }

    @Test
    fun `a filled in P60 reads back as the figures it was made from`() {
        val manual =
            UkP60Strategies.ManualP60(
                employer = "ACME WIDGETS LIMITED",
                employeeNumber = "4711",
                taxYear = 2022,
                taxCode = "1257L",
                niLetter = "A",
                niBands = Triple(6396, 6000, 36000),
                pay = BigDecimal("50000.00"),
                tax = BigDecimal("7500.50"),
                employeeNi = BigDecimal("4000.25"),
                studentLoan = BigDecimal("1200.00"),
                postgraduateLoan = BigDecimal.ZERO,
            )
        val rows = map(*UkP60Strategies.manualP60Lines(manual).toTypedArray())
        val byLine = rows.associateBy { it.line() }
        assertEquals(
            setOf(P60Line.PAY, P60Line.TAX, P60Line.NATIONAL_INSURANCE, P60Line.STUDENT_LOAN),
            byLine.keys,
        )
        assertEquals(gbp("50000.00"), byLine.getValue(P60Line.PAY).transfer.amount)
        assertEquals(gbp("1200.00"), byLine.getValue(P60Line.STUDENT_LOAN).transfer.amount)
        assertEquals("2022", byLine.getValue(P60Line.TAX).attribute(WellKnownIds.P60_TAX_YEAR_ATTR_TYPE_NAME))
        assertEquals(
            LocalDate(2023, 4, 5),
            byLine
                .getValue(P60Line.PAY)
                .transfer.timestamp
                .toLocalDateTime(TimeZone.of("Europe/London"))
                .date,
        )
        assertNull(rows.firstOrNull { it.line() == P60Line.POSTGRADUATE_LOAN })
    }
}

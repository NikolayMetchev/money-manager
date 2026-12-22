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
import com.moneymanager.domain.model.csvstrategy.PdfLineConfig
import com.moneymanager.domain.model.rules.EXCLUDED_ATTRIBUTE_TYPE_NAME
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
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

    private fun MappingResult.Success.date() = transfer.timestamp.toLocalDateTime(TimeZoneContext.System.get("Europe/London")).date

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
                .toLocalDateTime(TimeZoneContext.System.get("Europe/London"))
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
            assertEquals(LocalDate(2025, 4, 5), row.date())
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
        assertEquals(LocalDate(2023, 4, 5), byLine.getValue(P60Line.TAX).date())
        assertEquals(
            LocalDate(2023, 4, 5),
            byLine
                .getValue(P60Line.PAY)
                .transfer.timestamp
                .toLocalDateTime(TimeZoneContext.System.get("Europe/London"))
                .date,
        )
        assertNull(rows.firstOrNull { it.line() == P60Line.POSTGRADUATE_LOAN })
    }

    // A substitute P60 Sage's payroll prints (`P60 (2017-18)(Substitute)(Sage)`), as pdfium reads it: the year only in the
    // form's name, the works number after the National Insurance number, and the tax code and totals below their labels.
    private val sageSubstitute =
        arrayOf(
            "Employee's Details",
            "P60 End of Year Certificate",
            "Tax year to 5 April   2018",
            "National Insurance Number             Works/payroll number",
            "Please keep this certificate in a safe place as you",
            "QQ   12    34    56   C           4711",
            "Pay                Tax deducted",
            "0.00                0.00",
            "39333.30            5564.80",
            "Total for year",
            "39333.30            5564.80",
            "Final tax code",
            "1150L",
            "A              5880              2280             31136               3739.20",
            "0.00                      0.00                     0.00",
            "Your employer's full name and address (including postcode)",
            "Other details",
            "ACME WIDGETS LIMITED",
            "Student Loan Deductions",
            "1 High Street",
            "P60 (2017-18)(Substitute)(Sage)                   Do not destroy",
        )

    // A substitute P60 IRIS's payroll prints (`P60 (2018-2019) (Substitute)`), whose columns put other boxes' text before
    // the works number and the totals, and a month 1 code's basis apart from it.
    private val irisSubstitute =
        arrayOf(
            "P60 End of Year Certificate",
            "Tax year to 5 April       2019",
            "To the employee:                           National Insurance number        Works/payroll number",
            "Please keep this certificate in a safe place as you         QQ  12  34  56  C              4711",
            "By law you are required to tell                                 *          9120.11              3073.00",
            "HM Revenue and Customs     Total for year             9120.11              3073.00",
            "Final tax code              0T  M1",
            "A                 503               199               3161                 484.46",
            "Other details                                       Your employer's full name and address (including postcode)",
            "ACME WIDGETS LIMITED",
            "£                   1 High Street",
            "P60 (2018-2019) (Substitute) (IRIS Software Limited)        Do not destroy",
        )

    private fun assertP60(
        lines: Array<String>,
        taxYear: Int,
        taxCode: String,
        pay: String,
        tax: String,
        ni: String,
    ) {
        val rows = map(*lines)
        val byLine = rows.associateBy { it.line() }
        assertEquals(setOf(P60Line.PAY, P60Line.TAX, P60Line.NATIONAL_INSURANCE), byLine.keys)
        assertEquals(3, rows.size)
        assertEquals(gbp(pay), byLine.getValue(P60Line.PAY).transfer.amount)
        assertEquals(gbp(tax), byLine.getValue(P60Line.TAX).transfer.amount)
        assertEquals(gbp(ni), byLine.getValue(P60Line.NATIONAL_INSURANCE).transfer.amount)
        val pays = byLine.getValue(P60Line.PAY).transfer
        assertEquals(employer.id to payroll.id, pays.sourceAccountId to pays.targetAccountId)
        assertEquals(
            LocalDate(taxYear + 1, 4, 5),
            pays.timestamp.toLocalDateTime(TimeZoneContext.System.get("Europe/London")).date,
        )
        rows.forEach { row ->
            assertEquals("ACME WIDGETS LIMITED #4711", row.attribute(WellKnownIds.P60_ATTR_TYPE_NAME))
            assertEquals(LocalDate(taxYear + 1, 4, 5), row.date())
            assertEquals(taxCode, row.attribute(WellKnownIds.P60_TAX_CODE_ATTR_TYPE_NAME))
        }
    }

    @Test
    fun `a substitute P60 with its tax code and totals below their labels is read`() {
        assertP60(sageSubstitute, taxYear = 2017, taxCode = "1150L", pay = "39333.30", tax = "5564.80", ni = "3739.20")
    }

    @Test
    fun `a substitute P60 with text from other boxes beside its figures is read`() {
        assertP60(irisSubstitute, taxYear = 2018, taxCode = "0TM1", pay = "9120.11", tax = "3073.00", ni = "484.46")
    }

    // The scans below are as the bundled OCR reads them: words dropped from the title, columns run together, boxes'
    // edges read as `|` and `[`, wide gaps inside names.

    // Moorepay's 2002-2006 form: the year alone after the employer, previous, this and total pay on one line.
    private val moorepayEarly =
        arrayOf(
            "P60                                        End of Year Certificate",
            "Your employer's name and address                                            Tax           5",
            "year to   April",
            "ACME  WIDGETS  LIMITED                                                                                       2004",
            "National Insurance no.     QQ123456C               Sex     M",
            "Payroll no.        24        /  04711   M-P960",
            "A          4008                   612               20767               2290.22",
            "In previous employment(s)                   In this employment                       Total for year              Final Tax Code",
            "461L",
            "1000.00             100.00          25783.30            4420.88            26783.30          4520.88",
        )

    // ADP's 2006-2009 form: three pairs (previous employments, this employment, the total), each above its label.
    private val adpEarly =
        arrayOf(
            "P60  End  of Year Cen....ate  2006    07",
            "|  Tax Year to 5 April 2007",
            "HM Revenue & Customs Office Name                                             mployer's name and address",
            "CHAPEL WHARF                                      |       ACME WIDGETS LIMITED",
            "National Insurance Number         Employee Works/Payroll Number",
            "| QQ123456C           |   |  ooo4711                 |",
            "A             3276               504          20695            2461.31",
            "15282.00                 2792.53",
            "In prevics erpioj ments)                                                       Student Loan Deductions",
            "42955.60               12234.67                           1387",
            "58237.60               15027.20",
            "Total for year",
            "Final Tax Code",
            "503L",
        )

    // Moorepay's 2010-2014 form: no table letter, four bands, the pay beside its label and the tax below it.
    private val moorepayLate =
        arrayOf(
            "P60 End     Year Certificate                                                              Do Not",
            "‘Employer's name and address                                   HM Revenue & Customs Office      Tax Year to",
            "5 April",
            "ACME  WIDGETS  LIMITED",
            "5TH  FLOOR                                              CHAPEL  WHARF  AREA      951/K8072        2011",
            "|Employee's sumame                                 First two forenames            Works/payroll number etc.",
            "DOE                                     JANE             MARY                         0004711                                 (437)",
            "4210                    550                28610             3190                4996.35",
            "Final tax code              Employee's Widows & Orphans/   Week53 payment",
            "123750.06           44644 .28    If refund",
            "477LM1",
            "Total for year                      123750.06",
            "44644 .28",
        )

    // ADP's 2019-2021 form: the works number alone in its box, and the tax below the pay.
    private val adpLate =
        arrayOf(
            "P60  End of Year Certificate 2020-21",
            "Tax Year to 5 April 2021  |",
            "Employer's name and address",
            "ACME WIDGETS LIMITED",
            "Employee Works/Payroll Number",
            "T7           B                    _[4711/C148              |",
            "shouldbeusedfor your tax return if you get one)                   112815.41                 35330.23",
            "Total for year                                              112815.41",
            "35330.23",
            "Final Tax Code",
            "560TW1",
        )

    private fun assertFigures(
        lines: Array<String>,
        taxYear: Int,
        taxCode: String,
        vararg figures: Pair<P60Line, String>,
    ) {
        val rows = map(*lines)
        assertEquals(figures.toMap().mapValues { gbp(it.value) }, rows.associate { checkNotNull(it.line()) to it.transfer.amount })
        rows.forEach { row ->
            assertEquals("ACME WIDGETS LIMITED #4711", row.attribute(WellKnownIds.P60_ATTR_TYPE_NAME))
            assertEquals(LocalDate(taxYear + 1, 4, 5), row.date())
            assertEquals(taxCode, row.attribute(WellKnownIds.P60_TAX_CODE_ATTR_TYPE_NAME))
        }
    }

    @Test
    fun `every scanned layout is recognised as a P60`() {
        val columns = mapOf(PdfLineConfig.TEXT to 0)
        listOf(moorepayEarly, adpEarly, moorepayLate, adpLate).forEach { lines ->
            val sample = lines.mapIndexed { index, text -> CsvRow(index + 1L, listOf(text)) }
            assertTrue(strategy.contentScore(sample, columns) > 0, lines.first())
        }
    }

    @Test
    fun `a scan with every pay on one line reads the total and the employee contributions`() {
        assertFigures(
            moorepayEarly,
            2003,
            "461L",
            P60Line.PAY to "26783.30",
            P60Line.TAX to "4520.88",
            P60Line.NATIONAL_INSURANCE to "2290.22",
        )
    }

    @Test
    fun `a scan with its totals above their label reads the third pair`() {
        assertFigures(
            adpEarly,
            2006,
            "503L",
            P60Line.PAY to "58237.60",
            P60Line.TAX to "15027.20",
            P60Line.NATIONAL_INSURANCE to "2461.31",
        )
    }

    @Test
    fun `a scan with no table letter and an amount split by the OCR is read`() {
        assertFigures(
            moorepayLate,
            2010,
            "477LM1",
            P60Line.PAY to "123750.06",
            P60Line.TAX to "44644.28",
            P60Line.NATIONAL_INSURANCE to "4996.35",
        )
    }

    @Test
    fun `a scan with its works number boxed and the tax below the pay is read`() {
        assertFigures(adpLate, 2020, "560TW1", P60Line.PAY to "112815.41", P60Line.TAX to "35330.23")
    }
}

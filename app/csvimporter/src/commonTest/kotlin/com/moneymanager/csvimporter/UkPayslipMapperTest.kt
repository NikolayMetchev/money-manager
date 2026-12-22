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

/** The built-in UK payslip strategy (`UkPayslipStrategies.buildUkPayslipStrategy`) over its payslips' layouts. */
class UkPayslipMapperTest {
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

    // The year to date: none of it is this payslip's, and its amount paid repeats the payslip's own.
    private val yearToDate =
        arrayOf(
            "Running Totals                                               Amount Paid",
            "Tax Year to Date                                    Accumulations             Earnings                   11,400.00",
            "Gross Pay                    11,400.00       Employer Pension - Royal London        600.00   Deductions     2,520.00",
            "Net Pay                     740.00",
            "Tax                          1,800.00",
            "Student Loan                                                                            Payment Method                Bacs",
        )

    private val weekly2024 =
        arrayOf(
            *header2024,
            "Salary                                       52,000.0000         1,000.00   Tax (Code 1257L W1)                       150.00",
            "Salary Exchange - Royal London                                    -50.00   NI (Category A)                             60.00",
            "Total                                  Earnings          950.00     Total      Deductions         210.00",
            *yearToDate,
            "Amount Paid                 740.00",
            "Annual Salary               52,000.00",
            "Amount Paid          740.00",
        )

    @Test
    fun `a pay date on a separate line is captured without inventing an employee number`() {
        val input = weekly2024.map { line -> if ("Pay Day" in line) "Pay Day 05/04/2024" else line }
        val staged = PdfRowAssembler(checkNotNull(strategy.config.pdfLines)).assemble(lines(*input.toTypedArray()))
        val payDate = staged.headers.indexOf("payDate")
        val employeeNumber = staged.headers.indexOf("employeeNumber")
        assertEquals(setOf("05/04/2024"), staged.rows.map { it[payDate] }.toSet())
        assertEquals(setOf(""), staged.rows.map { it[employeeNumber] }.toSet())
        mapRows(*input.toTypedArray()).forEach { assertIs<MappingResult.Error>(it) }
    }

    @Test
    fun `employee number and date can be read from adjacent header lines`() {
        val input =
            weekly2024.flatMap { line ->
                if ("Pay Day" in line) listOf("4711   Mr. A", "Pay Day 05/04/2024") else listOf(line)
            }
        assertEquals(map(*weekly2024).map { it.line() }, map(*input.toTypedArray()).map { it.line() })
    }

    @Test
    fun `a narrow gap after the pay day label preserves the payslip mapping`() {
        val narrowGap = weekly2024.map { it.replace(Regex("Pay Day +"), "Pay Day ") }
        assertEquals(map(*weekly2024).map { it.line() }, map(*narrowGap.toTypedArray()).map { it.line() })
    }

    @Test
    fun `a payslip books gross pay in deductions and net pay out of the payroll account`() {
        val rows = map(*weekly2024).filterNot { it.line()?.accumulation == true }
        assertEquals(
            listOf(
                PayslipLine.EARNING,
                PayslipLine.DEDUCTION,
                PayslipLine.EARNING,
                PayslipLine.DEDUCTION,
                PayslipLine.GROSS,
                PayslipLine.NET,
            ),
            rows.map { it.line() },
        )
        assertEquals(
            listOf("Salary", "Tax (Code 1257L W1)", "Salary Exchange - Royal London", "NI (Category A)", "Gross pay", "Net pay"),
            rows.map { it.transfer.description },
        )
        val byDescription = rows.associateBy { it.transfer.description }
        val gross = byDescription.getValue("Gross pay")
        assertEquals(employer.id to payroll.id, gross.transfer.sourceAccountId to gross.transfer.targetAccountId)
        assertEquals(gbp("950.00"), gross.transfer.amount)
        assertEquals(
            LocalDate(2024, 6, 28),
            gross.transfer.timestamp
                .toLocalDateTime(TimeZoneContext.System.get("Europe/London"))
                .date,
        )

        val tax = byDescription.getValue("Tax (Code 1257L W1)")
        assertEquals(payroll.id to hmrc.id, tax.transfer.sourceAccountId to tax.transfer.targetAccountId)
        assertEquals(hmrc.id, byDescription.getValue("NI (Category A)").transfer.targetAccountId)

        val net = byDescription.getValue("Net pay")
        assertEquals(payroll.id, net.transfer.sourceAccountId)
        assertEquals(gbp("740.00"), net.transfer.amount)
        assertEquals(net.transfer.targetAccountId, net.unidentifiedCounterpartyAccountId)
        assertEquals("Salary paid", net.newAccounts.single().name)

        rows.forEach {
            assertEquals("ACME WIDGETS LIMITED #4711", it.attribute(WellKnownIds.PAYSLIP_ATTR_TYPE_NAME))
            assertEquals("Week 12", it.attribute(WellKnownIds.PAYSLIP_PERIOD_ATTR_TYPE_NAME))
        }
    }

    @Test
    fun `the earnings are a breakdown of the gross pay`() {
        val rows = map(*weekly2024)
        val gross = rows.single { it.line() == PayslipLine.GROSS }
        assertNull(gross.attribute(EXCLUDED_ATTRIBUTE_TYPE_NAME))
        assertTrue(assertNotNull(gross.groupLeg).funding)
        val earnings = rows.filter { it.line() == PayslipLine.EARNING }
        earnings.forEach { assertEquals(gross.groupLeg.key, assertNotNull(it.groupLeg).key) }
        val [sacrifice, salary] =
            earnings.partition { it.transfer.description.startsWith("Salary Exchange") }.let {
                it.first.single() to
                    it.second.single()
            }
        assertEquals(WellKnownIds.BREAKDOWN_EXCLUSION_REASON, salary.attribute(EXCLUDED_ATTRIBUTE_TYPE_NAME))
        // A salary sacrifice is paid by the employer into the pension it names, so it counts.
        assertNull(sacrifice.attribute(EXCLUDED_ATTRIBUTE_TYPE_NAME))
        assertEquals(employer.id, sacrifice.transfer.sourceAccountId)
        assertEquals("Royal London Pension", sacrifice.newAccounts.single().name)
        assertEquals(gbp("50.00"), sacrifice.transfer.amount)
        rows.filter { it.line() == PayslipLine.DEDUCTION || it.line() == PayslipLine.NET }.forEach { assertNull(it.groupLeg) }
    }

    @Test
    fun `deductions alone on their line go to HMRC or the pension they name`() {
        val rows =
            map(
                "4711     Ms Jane DOE     Pay Day   08/10/2021",
                "ACME WIDGETS LIMITED            Tax Week 28             ACME WIDGETS LIMITED",
                "Earnings                    Units          Rate      Amount      Deductions                   Amount",
                "Salary                                       52,000.0000         2,000.00   Tax (Code K485 W1)                       300.00",
                "NI (Category A)                             120.00",
                "Employees Nest Pension                     80.00",
                "Total                                 Earnings          2,000.00     Total      Deductions         500.00",
                *yearToDate,
                "Amount Paid                 1,500.00",
            )
        val deductions = rows.filter { it.line() == PayslipLine.DEDUCTION }
        assertEquals(listOf("Tax (Code K485 W1)", "NI (Category A)", "Employees Nest Pension"), deductions.map { it.transfer.description })
        assertEquals(listOf(hmrc.id, hmrc.id), deductions.take(2).map { it.transfer.targetAccountId })
        assertEquals(
            "Employees Nest Pension",
            deductions
                .last()
                .newAccounts
                .single()
                .name,
        )
        assertEquals(listOf(gbp("300.00"), gbp("120.00"), gbp("80.00")), deductions.map { it.transfer.amount })
        assertEquals(gbp("1500.00"), rows.single { it.line() == PayslipLine.NET }.transfer.amount)
        assertEquals("Week 28", rows.first().attribute(WellKnownIds.PAYSLIP_PERIOD_ATTR_TYPE_NAME))
    }

    @Test
    fun `a tax refund alone on its line comes back from HMRC`() {
        val rows =
            map(
                "4711     Ms Jane DOE     Pay Day   08/10/2021",
                "ACME WIDGETS LIMITED            Tax Week 28             ACME WIDGETS LIMITED",
                "Earnings                    Units          Rate      Amount      Deductions                   Amount",
                "Salary                                       52,000.0000         1,000.00   NI (Category A)                       60.00",
                "Tax (Code 1257L W1)                         -50.00",
                "Total                                 Earnings          1,000.00     Total      Deductions         10.00",
                *yearToDate,
                "Amount Paid                 990.00",
            )
        val refund = rows.single { it.transfer.description == "Tax (Code 1257L W1)" }
        assertEquals(PayslipLine.DEDUCTION, refund.line())
        assertEquals(hmrc.id to payroll.id, refund.transfer.sourceAccountId to refund.transfer.targetAccountId)
        assertEquals(gbp("50.00"), refund.transfer.amount)
        assertNull(refund.attribute(EXCLUDED_ATTRIBUTE_TYPE_NAME))
    }

    @Test
    fun `a monthly payslip leaves its notional items out`() {
        val rows =
            map(
                "4711                                        Ms Jane DOE                       Pay Day   30/11/2026",
                "ACME WIDGETS LIMITED             Tax Month 8                 Acme Widgets Ltd GB01",
                "Earnings                    Units          Rate      Amount      Deductions                   Amount",
                "*Payrolled Medical                                                  100.00   Tax (Code K100 M1)                       900.00",
                "Salary                                       60,000.0000         5,000.00   NI (Category A)                             300.00",
                "SS-Royal London Employee                                        -250.00",
                "Total                                  Earnings         4,750.00     Total      Deductions         1,200.00",
                "*Notional pay items have been shown but not paid*",
                *yearToDate,
                "Amount Paid                 3,550.00",
            ).filterNot { it.line()?.accumulation == true }
        assertEquals(
            listOf("Tax (Code K100 M1)", "Salary", "NI (Category A)", "SS-Royal London Employee", "Gross pay", "Net pay")
                .sorted(),
            rows.map { it.transfer.description }.sorted(),
        )
        val earnings = rows.filter { it.line() == PayslipLine.EARNING }.map { it.transfer.description }
        assertEquals(listOf("Salary", "SS-Royal London Employee"), earnings)
        val sacrifice = rows.single { it.transfer.description == "SS-Royal London Employee" }
        assertEquals(employer.id, sacrifice.transfer.sourceAccountId)
        assertEquals("Royal London Pension", sacrifice.newAccounts.single().name)
        assertEquals("Month 8", rows.first().attribute(WellKnownIds.PAYSLIP_PERIOD_ATTR_TYPE_NAME))
    }

    @Test
    fun `each employment books through its own payroll account`() {
        val rows =
            map(
                "90210                                        Ms Jane DOE                       Pay Day   28/06/2024",
                "GLOBEX CORPORATION LTD            Tax Week 12             GLOBEX CORPORATION LTD",
                "Earnings                    Units          Rate      Amount      Deductions                   Amount",
                "Salary                                       26,000.0000           500.00   Tax (Code BR W1)                       100.00",
                "Total                                  Earnings          500.00     Total      Deductions         100.00",
                *yearToDate,
                "Amount Paid                 400.00",
            )
        assertEquals(
            setOf("Payroll: GLOBEX CORPORATION LTD #90210", "GLOBEX CORPORATION LTD", "Salary paid"),
            rows.flatMap { row -> row.newAccounts.map { it.name } }.toSet(),
        )
        rows.forEach { assertEquals("GLOBEX CORPORATION LTD #90210", it.attribute(WellKnownIds.PAYSLIP_ATTR_TYPE_NAME)) }
    }

    @Test
    fun `an earning beside a pension deduction stays two rows`() {
        val rows =
            map(
                *header2024,
                "Salary                                       52,000.0000         1,000.00   Employees Nest Pension                       80.00",
                "Total                                  Earnings        1,000.00     Total      Deductions          80.00",
                *yearToDate,
                "Amount Paid                 920.00",
            )
        assertEquals(
            listOf("Salary" to PayslipLine.EARNING, "Employees Nest Pension" to PayslipLine.DEDUCTION),
            rows.take(2).map { it.transfer.description to it.line() },
        )
    }

    @Test
    fun `a payslip filled in by hand reads back as the payslip it describes`() {
        val manual =
            UkPayslipStrategies.ManualPayslip(
                employer = "ACME WIDGETS LIMITED",
                employeeNumber = "4711",
                payDate = LocalDate(2024, 7, 5),
                periodKind = "Week",
                periodNumber = 13,
                earnings =
                    listOf(
                        UkPayslipStrategies.ManualItem("Salary", BigDecimal("1000")),
                        UkPayslipStrategies.ManualItem("Salary Exchange - Royal London", BigDecimal("-50.5")),
                    ),
                deductions =
                    listOf(
                        UkPayslipStrategies.ManualItem("Tax (Code 1257L W1)", BigDecimal("150.00")),
                        UkPayslipStrategies.ManualItem("NI (Category A)", BigDecimal("60")),
                        UkPayslipStrategies.ManualItem("Cycle Scheme", BigDecimal("20.25")),
                    ),
            )
        val rows = map(*UkPayslipStrategies.manualPayslipLines(manual).toTypedArray())
        assertEquals(
            listOf(
                "Salary" to PayslipLine.EARNING,
                "Tax (Code 1257L W1)" to PayslipLine.DEDUCTION,
                "Salary Exchange - Royal London" to PayslipLine.EARNING,
                "NI (Category A)" to PayslipLine.DEDUCTION,
                "Cycle Scheme" to PayslipLine.DEDUCTION,
                "Gross pay" to PayslipLine.GROSS,
                "Net pay" to PayslipLine.NET,
            ),
            rows.map { it.transfer.description to it.line() },
        )
        val byDescription = rows.associateBy { it.transfer.description }
        assertEquals(gbp("949.50"), byDescription.getValue("Gross pay").transfer.amount)
        assertEquals(gbp("719.25"), byDescription.getValue("Net pay").transfer.amount)
        assertEquals(gbp("50.50"), byDescription.getValue("Salary Exchange - Royal London").transfer.amount)
        assertEquals(
            LocalDate(2024, 7, 5),
            byDescription
                .getValue("Net pay")
                .transfer.timestamp
                .toLocalDateTime(TimeZoneContext.System.get("Europe/London"))
                .date,
        )
        rows.forEach {
            assertEquals("ACME WIDGETS LIMITED #4711", it.attribute(WellKnownIds.PAYSLIP_ATTR_TYPE_NAME))
            assertEquals("Week 13", it.attribute(WellKnownIds.PAYSLIP_PERIOD_ATTR_TYPE_NAME))
        }
    }

    @Test
    fun `employer contributions go from the employer into the pension and stay out of the payslip's own sums`() {
        val rows =
            map(
                *header2024,
                "Salary                                       52,000.0000         1,000.00   Tax (Code 1257L W1)                       150.00",
                "Total                                  Earnings          1,000.00     Total      Deductions         150.00",
                *yearToDate,
                "Amount Paid                 850.00",
                "ER-Royal London Employer          50.00",
                "Employers NEST Pension            40.00",
                "Employer Pension - Fidelity       30.00",
                "Employer's NI                   3,003.10",
            )
        val contributions = rows.filter { it.line() == PayslipLine.EMPLOYER_CONTRIBUTION }
        assertEquals(
            listOf("Royal London Pension", "Employees Nest Pension", "Fidelity Pension"),
            contributions.map { it.newAccounts.single().name },
        )
        assertEquals(listOf("50.00", "40.00", "30.00").map(::gbp), contributions.map { it.transfer.amount })
        contributions.forEach {
            assertEquals(employer.id, it.transfer.sourceAccountId)
            assertNull(it.attribute(EXCLUDED_ATTRIBUTE_TYPE_NAME))
            assertNull(it.groupLeg)
        }
    }

    @Test
    fun `a real payslip's employer contribution is read from beside the year to date`() {
        val rows =
            map(
                "1258                                        Mr Nikolay METCHEV                       Pay Day   30/05/2025",
                "PAXOS TECHNOLOGY LIMITED             Tax Month 2                 Paxos Technology Ltd GB01",
                "Earnings                    Units          Rate      Amount      Deductions                   Amount",
                "Salary                                       151,020.0000        12,585.00   NI (Category A)                             406.61",
                "SS-Royal London Employee                                        -629.25",
                "Total                                  Earnings        11,955.75     Total      Deductions         5,002.91",
                "Running Totals                                               Amount Paid",
                "Gross Pay                    24,158.50       ER-Royal London Employer            1,271.50   Deductions                  5,002.91",
                "Amount Paid                 6,952.84",
                "Net Pay                     6,952.84",
                "Employee's NI                    818.16                                                    Employer's Contributions",
                "Employer's NI                   3,498.67",
                "SS-Royal London Employee          629.25",
                "ER-Royal London Employer          629.25",
            )
        // The contribution rows follow the net pay, so restaging an imported payslip never moves the net pay row, and the
        // bank record observed on it stays with it.
        assertTrue(
            rows.indexOfFirst { it.line() == PayslipLine.NET } < rows.indexOfFirst { it.line() == PayslipLine.EMPLOYER_CONTRIBUTION },
        )
        val contribution = rows.single { it.line() == PayslipLine.EMPLOYER_CONTRIBUTION }
        assertEquals(gbp("629.25"), contribution.transfer.amount)
        assertEquals("Royal London Pension", contribution.newAccounts.single { it.name.endsWith("Pension") }.name)
    }

    @Test
    fun `the employer's National Insurance is paid to HMRC and is not the employee's deduction`() {
        val rows =
            map(
                *header2024,
                "Salary                                       52,000.0000         1,000.00   NI (Category A)                           60.00",
                "Total                                  Earnings          1,000.00     Total      Deductions         60.00",
                *yearToDate,
                "Amount Paid                 940.00",
                "Employee's NI                    818.16                                                    Employer's Contributions",
                "Employer's NI                   3,498.67",
                "NI (Category A)                  1,730.81",
                "Amount Paid          940.00",
            )
        val employerNi = rows.single { it.line() == PayslipLine.EMPLOYER_CONTRIBUTION }
        assertEquals("Employer NI (Category A)", employerNi.transfer.description)
        assertEquals(gbp("1730.81"), employerNi.transfer.amount)
        // HMRC is the row's own account and the money comes in from the employer, as with a salary sacrifice.
        assertEquals(employer.id, employerNi.transfer.sourceAccountId)
        assertEquals(hmrc.id, employerNi.transfer.targetAccountId)
        assertEquals(gbp("60.00"), rows.single { it.line() == PayslipLine.DEDUCTION }.transfer.amount)
    }

    @Test
    fun `the full National Insurance spelling is the employer's too`() {
        val rows =
            map(
                *header2024,
                "Salary                                       52,000.0000         1,000.00   Tax (Code 1257L W1)                       150.00",
                "Total                                  Earnings          1,000.00     Total      Deductions         150.00",
                *yearToDate,
                "Amount Paid                 850.00",
                "National Insurance (Category A)  100.00",
                "Amount Paid          850.00",
            )
        val employerNi = rows.single { it.line() == PayslipLine.EMPLOYER_CONTRIBUTION }
        assertEquals("Employer National Insurance (Category A)", employerNi.transfer.description)
        assertEquals(hmrc.id, employerNi.transfer.targetAccountId)
        assertTrue(UkPayslipStrategies.readableEmployerContribution(employerNi.transfer.description))
    }

    // A payroll that prints its columns unaligned: a label whose amount sits on the next line, a deduction beside it, a
    // summary figure among the items and an employer's pension contribution beside the salary.
    private val monthly2019 =
        arrayOf(
            "Widget Works Limited",
            "Doe Jane                Emp No: 37        NI No :XX000000X     NI Rate: A  Tax Code:1250L",
            "Month No : 5                    Department:         Engineering           Payroll Date:  23/08/2019",
            "Payments           Qty   Rate  Amount            Deductions                  Summary this Month",
            "Salary                          8333.33  Employer Pension -       833.34",
            "Gross Taxable           7995.99",
            "Salary Sacrifice                     -416.67",
            "Mobile Phone Gross U                                                       PAYE Tax              2157.80",
            "17.15",
            "AXA Medical Benefit                  62.18                                 NIC                    489.10",
            "Total Payments          7933.81",
            "Total Deductions         2646.90",
            "Net Pay                5286.91",
            "Summary To-date",
            "Gross Taxable          40390.66",
            "Other Payments                    -62.18",
            "PAYE Tax             10946.20",
            "NIC                   2453.83",
            "Mr J Doe",
            "5-6 Alt Grove                                                     Net Pay               52993.87",
        )

    @Test
    fun `a payroll with unaligned columns books its pay and tax and National Insurance and employer pension`() {
        val rows = map(*monthly2019)
        val byDescription = rows.associateBy { it.transfer.description }
        assertEquals(
            listOf(
                "Salary",
                "Gross taxable",
                "Salary Sacrifice",
                "PAYE Tax",
                "Mobile Phone Gross U",
                "AXA Medical Benefit",
                "NIC",
                "Gross pay",
                "Net pay",
                "Employer Pension -",
                "Year to date Gross Taxable",
                "Year to date PAYE Tax",
                "Year to date NIC",
            ),
            rows.map { it.transfer.description },
        )
        assertEquals(gbp("17.15"), byDescription.getValue("Mobile Phone Gross U").transfer.amount)
        assertEquals(gbp("2157.80"), byDescription.getValue("PAYE Tax").transfer.amount)
        assertEquals(gbp("489.10"), byDescription.getValue("NIC").transfer.amount)
        assertEquals(gbp("7933.81"), byDescription.getValue("Gross pay").transfer.amount)
        assertEquals(gbp("5286.91"), byDescription.getValue("Net pay").transfer.amount)
        assertEquals(gbp("833.34"), byDescription.getValue("Employer Pension -").transfer.amount)
        // The tax and National Insurance go to HMRC, and the pension has no provider to name it for.
        assertEquals(hmrc.id, byDescription.getValue("PAYE Tax").transfer.targetAccountId)
        assertEquals(hmrc.id, byDescription.getValue("NIC").transfer.targetAccountId)
        listOf("Salary Sacrifice", "Employer Pension -").forEach { description ->
            val created = byDescription.getValue(description).newAccounts.map { it.name }
            assertEquals("Pension", created.single { it.endsWith("Pension") })
        }
        // The earnings (a sacrifice is booked as its absolute amount, the other way) add up to the total payments, and the
        // contribution follows the net pay.
        val earnings = rows.filter { it.line() == PayslipLine.EARNING }
        val paid =
            earnings.fold(BigDecimal.ZERO) { total, row ->
                val amount = row.transfer.amount.toDisplayValue()
                if (row.transfer.description == "Salary Sacrifice") total - amount else total + amount
            }
        assertEquals(BigDecimal("7933.81"), paid)
        val lines = rows.map { it.line() }
        assertTrue(lines.indexOf(PayslipLine.NET) < rows.indexOfFirst { it.transfer.description == "Employer Pension -" })
        rows.forEach {
            assertEquals("Widget Works Limited #37", it.attribute(WellKnownIds.PAYSLIP_ATTR_TYPE_NAME))
            assertEquals("Month 5", it.attribute(WellKnownIds.PAYSLIP_PERIOD_ATTR_TYPE_NAME))
        }
        assertEquals(
            LocalDate(2019, 8, 23),
            rows
                .first()
                .transfer.timestamp
                .toLocalDateTime(TimeZoneContext.System.get("Europe/London"))
                .date,
        )
    }

    @Test
    fun `a notional benefit whose amount is on the next line never takes a deduction's amount`() {
        val rows =
            map(
                "Widget Works Limited",
                "Doe Jane                Emp No: 37        NI No :XX000000X     NI Rate: A  Tax Code:1251T",
                "Month No : 1                    Department:         Engineering           Payroll Date:  25/04/2019",
                "Payments           Qty   Rate  Amount            Deductions                  Summary this Month",
                "Salary                          8333.33",
                "Gross Taxable           8412.65",
                "Mobile Phone Gross U                 17.14",
                "AXA Medical Benefit                                                        PAYE Tax              2322.60",
                "62.18",
                "NIC                    497.43",
                "Total Payments          8350.47",
                "Total Deductions         2820.03",
                "Net Pay                5530.44",
            )
        assertEquals(
            listOf("Salary", "Gross taxable", "Mobile Phone Gross U", "PAYE Tax", "AXA Medical Benefit", "NIC", "Gross pay", "Net pay"),
            rows.map { it.transfer.description },
        )
        assertEquals(gbp("2322.60"), rows.single { it.transfer.description == "PAYE Tax" }.transfer.amount)
        // The taxable pay is shown on the payslip, but never counted: it restates the pay and its benefits.
        val taxable = rows.single { it.transfer.description == "Gross taxable" }
        assertEquals(PayslipLine.GROSS_TAXABLE, taxable.line())
        assertEquals(gbp("8412.65"), taxable.transfer.amount)
        assertEquals("gross taxable pay", taxable.attribute(EXCLUDED_ATTRIBUTE_TYPE_NAME))
        // The benefit is no part of the gross pay: the employer pays it to the provider, never through the payroll.
        val benefit = rows.single { it.transfer.description == "AXA Medical Benefit" }
        assertEquals(PayslipLine.EMPLOYER_CONTRIBUTION, benefit.line())
        assertEquals(gbp("62.18"), benefit.transfer.amount)
        assertTrue(benefit.newAccounts.any { it.name == "AXA Medical Benefit" })
        assertNull(benefit.attribute(EXCLUDED_ATTRIBUTE_TYPE_NAME))
    }

    @Test
    fun `a benefit the payslip reverses goes back from its account to the employer`() {
        val rows =
            map(
                "Widget Works Limited",
                "Doe Jane                Emp No: 37        NI No :XX000000X     NI Rate: A  Tax Code:1251T",
                "Month No : 12                   Department:         Engineering           Payroll Date:  25/03/2020",
                "Payments           Qty   Rate  Amount            Deductions                  Summary this Month",
                "Salary                          8333.33",
                "AXA Medical Benefit                 -269.71                                 NIC                    0.00",
                "AXA Medical Benefit                 269.71",
                "Total Payments          8333.33",
                "Total Deductions         0.00",
                "Net Pay                8333.33",
            )
        val [reversal, payment] = rows.filter { it.transfer.description == "AXA Medical Benefit" }
        assertEquals(gbp("269.71"), reversal.transfer.amount)
        assertEquals(payment.transfer.sourceAccountId, reversal.transfer.targetAccountId)
        assertEquals(payment.transfer.targetAccountId, reversal.transfer.sourceAccountId)
    }
}

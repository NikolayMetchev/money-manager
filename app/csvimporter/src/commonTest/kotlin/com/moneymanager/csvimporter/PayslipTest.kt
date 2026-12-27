package com.moneymanager.csvimporter

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.ImportRecord
import com.moneymanager.domain.model.LineAccount
import com.moneymanager.domain.model.PayPeriod
import com.moneymanager.domain.model.Standing
import com.moneymanager.domain.model.StatedFigure
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant

class PayslipTest {
    @Test
    fun `one payslip claims gross pay tax pension and net pay and itemises its earnings`() =
        runTest {
            val text =
                listOf(
                    "Employee No. 1234",
                    "Pay Day 31/01/2026",
                    "Example Limited  Tax Month 10",
                    "Earnings   Rate   Amount   Deductions   Amount",
                    "Salary   2700.00   Tax   420.00",
                    "Overtime   300.00   NI (Category A)   180.00",
                    "Employees Pension   100.00",
                    "Total Earnings   3000.00   Total Deductions   700.00",
                    "Net Pay   2300.00",
                )
            val file = SourceFile("payslip.pdf", ByteArray(0), typed = mapOf(0 to text))
            val batch = assertIs<FileReading.Read>(readFile(file, NOW)).file.batch
            assertTrue(batch.unread.isEmpty(), batch.unread.toString())
            val record = batch.records.single()
            val claimed = record.lines.filter { it.standing == Standing.Claimed }
            assertEquals(4, claimed.size)
            val amounts =
                claimed.associate {
                    (it.account as LineAccount.Reported)
                        .record.names
                        .firstOrNull()
                        ?.value to it.amount.toString()
                }
            assertEquals(mapOf("Example Limited" to "-3000", "HMRC" to "600", "Pension" to "100", null to "2300"), amounts)
            assertEquals(listOf("Salary", "Overtime"), claimed.first().subLines.map { it.description })
        }

    @Test
    fun `a payroll with its net heading above the deduction total reads the printed period`() =
        runTest {
            val text =
                listOf(
                    "Example Limited  Tax Period:  10  Name:  Employee",
                    "Date:  31JAN26  Number:  0001234",
                    "Payments   Amount   Deductions   Amount",
                    "SALARY   3000.00   TAX   420.00",
                    "NIAEE   180.00",
                    "NET PAY",
                    "2400.00   Total Deductions   600.00",
                    "Total Payments   3000.00",
                )
            val batch =
                assertIs<FileReading.Read>(readFile(SourceFile("payslip.pdf", ByteArray(0), typed = mapOf(0 to text)), NOW)).file.batch
            assertTrue(batch.unread.isEmpty())
            assertEquals(
                listOf("-3000", "600", "2400"),
                batch.records
                    .single()
                    .lines
                    .filter { it.standing == Standing.Claimed }
                    .map { it.amount.toString() },
            )
        }

    @Test
    fun `a scanned payroll reads split header fields and ruled columns`() =
        runTest {
            val text =
                listOf(
                    "(1234",
                    "Employee Name   Pay",
                    "Day 31/01/2026",
                    "Tax Week 43                 Example Limited |",
                    "Earnings   Rate   Amount   Deductions   Amount",
                    "Salary   '150.0000   3000.00   Tax   420.00 |",
                    "NI (Category A)   180.00 |",
                    "Total    Earnings 3000.00    Total Deductions 600.00",
                    "Amount Paid   2400.00 |",
                )
            val file = SourceFile("payslip.pdf", ByteArray(0), typed = mapOf(0 to text))
            val batch = assertIs<FileReading.Read>(readFile(file, NOW)).file.batch
            assertTrue(batch.unread.isEmpty(), batch.unread.toString())
            assertEquals(
                listOf("-3000", "600", "2400"),
                batch.records
                    .single()
                    .lines
                    .filter { it.standing == Standing.Claimed }
                    .map { it.amount.toString() },
            )
        }

    @Test
    fun `the running total of an employer is not what it paid this period`() =
        runTest {
            assertEquals(CONTRIBUTED, claimedFrom(TWO_COLUMNS))
        }

    @Test
    fun `employer contributions with no heading start at its national insurance`() =
        runTest {
            for (label in listOf("Employer NI (category A)", "Employer NI(Category A)", "Employer NI")) {
                assertEquals(CONTRIBUTED, claimedFrom(TWO_COLUMNS.take(9) + "$label   105.00" + "Employers Pension   260.00"), label)
            }
        }

    @Test
    fun `a pension is named after the provider that the payslip prints`() =
        runTest {
            val labels =
                listOf(
                    Triple("Harbour Pension   100.00", "2900.00", "Harbour Pension"),
                    Triple("Employees Pension   100.00", "2900.00", "Pension"),
                    Triple("Salary Exchange - Harbour   -100.00", "2900.00", "Harbour Pension"),
                    Triple("SS-Harbour   -100.00", "2900.00", "Harbour Pension"),
                    Triple("Company Pension   100.00", "2900.00", "Pension"),
                )
            for ([line, net, account] in labels) {
                val claimed = claimedFrom(payslip(line, net))
                assertTrue(account in claimed.keys, "$line gave $claimed")
            }
        }

    @Test
    fun `a sacrifice and an employer pension are one pension however the payroll labels them`() =
        runTest {
            val text =
                payslip("SS-Harbour Life Employee   -100.00", "2900.00") +
                    listOf("Employer's Contributions", "ER-Harbour Life Employer   60.00")
            assertEquals("160", claimedFrom(text)["Harbour Life Pension"])
        }

    @Test
    fun `expenses that were paid back are not part of the gross pay`() =
        runTest {
            val record = recordFrom(payslip("Travel Expenses   50.00", "3050.00"))
            val employer = record.lines.single { it.amount < BigDecimal.ZERO && it.standing == Standing.Claimed }
            assertEquals(
                listOf("Salary" to "Gross pay", "Travel Expenses" to null),
                employer.subLines.map { it.description to it.figures.singleOrNull()?.figure },
            )
            assertTrue(record.lines.none { it.standing is Standing.Stated })
        }

    @Test
    fun `a payslip states its month or week and the tax year that it is in`() =
        runTest {
            suspend fun periodOf(heading: String) = recordFrom(payslip("Tax   420.00", "2580.00", heading)).payPeriod
            val month = PayPeriod(LocalDate(2026, 1, 6), LocalDate(2026, 2, 5), LocalDate(2025, 4, 6))
            assertEquals(month, periodOf("Example Limited  Tax Month 10"))
            assertEquals(month, periodOf("Month No 10"))
            assertEquals(month, periodOf("Tax Period 10"))
            val week = PayPeriod(LocalDate(2026, 1, 25), LocalDate(2026, 1, 31), LocalDate(2025, 4, 6))
            assertEquals(week, periodOf("Example Limited  Tax Week 43"))
            assertEquals(week, periodOf("Tax Period 43"))
        }

    @Test
    fun `what was given up is read so far whichever sign and label it is printed with`() =
        runTest {
            suspend fun totalOf(
                printed: String,
                item: String = "SS-Harbour   -100.00",
            ) = recordFrom(payslip(item, "2900.00") + listOf("Tax Year to Date", printed))
                .lines
                .mapNotNull { line ->
                    val stated = (line.standing as? Standing.Stated)?.figure as? StatedFigure.Total
                    stated?.let { it.figure.figure to line.amount.toString() }
                }.filter { it.first.startsWith("Given up") }
            val harbour = listOf("Given up for Harbour Pension" to "500")
            assertEquals(harbour, totalOf("SS-Harbour   500.00"))
            assertEquals(harbour, totalOf("SS-Harbour TD   -500.00"))
            assertEquals(harbour, totalOf("Salary Exchange - Harbour YTD   500.00-"))
            // A label that names no provider takes the one that the payslip names, and else it is just a pension.
            assertEquals(harbour, totalOf("Salary Sacrifice   500.00"))
            val unnamed = totalOf("Salary Sacrifice   500.00", "Salary Sacrifice   -100.00")
            assertEquals(listOf("Given up for a pension" to "500"), unnamed)
        }

    @Test
    fun `every figure that is printed for the year so far is read`() =
        runTest {
            val text =
                payslip("Tax   420.00", "2580.00") +
                    listOf(
                        "Tax Year to Date",
                        "Gross Pay   28,000.00",
                        "Tax   2,460.00",
                        "National Insurance   1,380.00",
                        "Employer's NI   1,500.00",
                        "Employee Pension   1,240.00",
                        "Employers Pension YTD   1,860.00",
                        "Student Loan   300.00",
                        "Postgraduate Loan   90.00",
                    )
            val totals =
                recordFrom(text).lines.mapNotNull { line ->
                    val stated = (line.standing as? Standing.Stated)?.figure as? StatedFigure.Total
                    stated?.let { it.figure.figure to line.amount.toString() }
                }
            assertEquals(
                listOf(
                    "Gross pay" to "-3050",
                    "Gross pay" to "-28000",
                    "Income tax" to "2460",
                    "National Insurance" to "1380",
                    "Employer NI" to "1500",
                    "Pension" to "1240",
                    "Employer pension" to "1860",
                    "Student loan" to "300",
                    "Postgraduate loan" to "90",
                ),
                totals,
            )
        }

    private fun payslip(
        item: String,
        net: String,
        heading: String = "Example Limited  Tax Month 10",
    ) = listOf(
        "Example Limited",
        "Employee No. 1234",
        "Pay Day 31/01/2026",
        heading,
        "Earnings   Rate   Amount   Deductions   Amount",
        "Salary   3000.00",
        item,
        "Total Earnings 3050.00",
        "Net Pay   $net",
    )

    private suspend fun recordFrom(text: List<String>): ImportRecord {
        val file = SourceFile("payslip.pdf", ByteArray(0), typed = mapOf(0 to text))
        val batch = assertIs<FileReading.Read>(readFile(file, NOW)).file.batch
        assertTrue(batch.unread.isEmpty(), batch.unread.toString())
        return batch.records.single()
    }

    private suspend fun claimedFrom(text: List<String>): Map<String?, String> {
        val file = SourceFile("payslip.pdf", ByteArray(0), typed = mapOf(0 to text))
        val batch = assertIs<FileReading.Read>(readFile(file, NOW)).file.batch
        assertTrue(batch.unread.isEmpty(), batch.unread.toString())
        return batch.records
            .single()
            .lines
            .filter { it.standing == Standing.Claimed }
            .associate { line ->
                (line.account as LineAccount.Reported)
                    .record.names
                    .firstOrNull()
                    ?.value to line.amount.toString()
            }
    }

    @Test
    fun `employer contributions with a lowercase category are separate from employee deductions`() =
        runTest {
            val text =
                listOf(
                    "Employee No. 1234",
                    "Pay Day 31/01/2026",
                    "Example Limited  Tax Month 10",
                    "Earnings   Rate   Amount   Deductions   Amount",
                    "Salary   3000.00",
                    "Tax   420.00",
                    "NI (category A)   180.00",
                    "Employees Pension   100.00",
                    "Total Earnings 3000.00",
                    "Total Deductions 700.00",
                    "Net Pay   2300.00",
                    "Employer's Contributions",
                    "NI (category A)   200.00",
                    "Employers Pension   150.00",
                )
            val file = SourceFile("payslip.pdf", ByteArray(0), typed = mapOf(0 to text))
            val batch = assertIs<FileReading.Read>(readFile(file, NOW)).file.batch
            assertTrue(batch.unread.isEmpty(), batch.unread.toString())
            val claimed =
                batch.records
                    .single()
                    .lines
                    .filter { it.standing == Standing.Claimed }
            val amounts =
                claimed.associate {
                    (it.account as LineAccount.Reported)
                        .record.names
                        .firstOrNull()
                        ?.value to it.amount.toString()
                }
            assertEquals(mapOf("Example Limited" to "-3350", "HMRC" to "800", "Pension" to "250", null to "2300"), amounts)
        }

    private companion object {
        val NOW = Instant.parse("2026-02-01T00:00:00Z")
        val CONTRIBUTED = mapOf("Example Limited" to "-3365", "HMRC" to "705", "Pension" to "360", null to "2300")
        val TWO_COLUMNS =
            listOf(
                "Employee No. 1234",
                "Pay Day 31/01/2026",
                "Example Limited  Tax Month 10",
                "Earnings   Rate   Amount   Deductions   Amount",
                "Salary   3000.00   Tax   420.00",
                "NI (Category A)   180.00",
                "Employees Pension   100.00",
                "Total Earnings   3000.00   Total Deductions   700.00",
                "Net Pay   2300.00",
                "Running Totals   Amount Paid",
                "Employee's NI   1,800.00   Employer's Contributions",
                "Employer's NI   1,050.00",
                "NI (Category A)   105.00",
                "Employers Pension   260.00",
            )
    }
}

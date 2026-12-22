package com.moneymanager.core.strategy

import com.moneymanager.core.model.LineAccount
import com.moneymanager.core.model.Standing
import kotlinx.coroutines.test.runTest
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
    }
}

package com.moneymanager.pages.pay

import com.moneymanager.core.engine.FileBatch
import com.moneymanager.core.strategy.FileReading
import com.moneymanager.core.strategy.SourceFile
import com.moneymanager.core.strategy.readFile
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private const val GIVEN_UP = "Given up for Harbour Life Pension"

/** A printed payslip of 3,000 pay, of which 100 is given up for a pension, with its totals so far. */
private class Sacrifice(
    val month: Int,
    val label: String,
    val tax: String,
    val net: String,
    val givenUpSoFar: String,
    val taxSoFar: String,
    val grossSoFar: String,
) {
    val date: LocalDate get() = LocalDate(2025, month + 3, 28)

    suspend fun file(): FileBatch {
        val text =
            listOf(
                "Employee No. 7",
                "Pay Day 28/0${month + 3}/2025",
                "Example Limited  Tax Month $month",
                "Earnings   Rate   Amount   Deductions   Amount",
                "Salary   3000.00   Tax   $tax",
                "$label   -100.00",
                "Total Earnings   2900.00   Total Deductions   $tax",
                "Net Pay   $net",
                "Tax Year to Date",
                "Gross Pay   $grossSoFar",
                "$label   $givenUpSoFar",
                "Tax   $taxSoFar",
            )
        val now = Instant.parse("2026-12-01T00:00:00Z")
        val source = SourceFile("payslip-$month.pdf", byteArrayOf(month.toByte()), typed = mapOf(0 to text))
        return assertIs<FileReading.Read>(readFile(source, now)).file
    }
}

private val APRIL = Sacrifice(1, "SS-Harbour Life Employee", "200.00", "2700.00", "100.00", "200.00", "2900.00")

private suspend fun PayLedger.slips(vararg payslips: Sacrifice) {
    add(payslips.map { it.file() })
    for (payslip in payslips) add(listOf(received(payslip.date, payslip.net.substringBefore('.').toInt())))
}

private suspend fun PayLedger.page(payslip: Sacrifice): PayslipPage {
    val row =
        pages
            .list(emptySet())
            .jobs
            .single()
            .years
            .flatMap { it.all }
            .single { it.name == "month ${payslip.month}" }
    return assertNotNull(pages.payslip(assertIs<PayslipRef>(row.ref).transaction))
}

class PaySacrificeTest {
    @Test
    fun `a salary sacrifice and a refund add up by their labels and direction`() =
        payLedger {
            val may = Sacrifice(2, "SS-Harbour Life Employee", "-50.00", "2950.00", "200.00", "150.00", "5800.00")
            slips(APRIL, may)
            val page = page(may)
            assertEquals(emptyList(), page.soFar.filterNot { it.agrees })
            assertEquals("100.00", page.soFar.single { it.figure == GIVEN_UP }.adds)
            assertEquals("200.00", page.soFar.single { it.figure == GIVEN_UP }.printed)
            assertEquals("−50.00", page.soFar.single { it.figure == "Income tax" }.adds)
            assertEquals("2,900.00", page.gross?.number)
            assertEquals(listOf("−100.00"), page.earnings.filter { it.note.startsWith("To ") }.map { it.amount.number })
        }

    @Test
    fun `a salary sacrifice renamed part way through the year is one running total`() =
        payLedger {
            val april = Sacrifice(1, "Salary Exchange - Harbour Life", "200.00", "2700.00", "100.00", "200.00", "2900.00")
            val may = Sacrifice(2, "SS-Harbour Life Employee", "200.00", "2700.00", "200.00", "400.00", "5800.00")
            slips(april, may)
            val page = page(may)
            assertEquals(listOf("200.00"), page.soFar.filter { it.figure.startsWith("Given up") }.map { it.expected })
            assertEquals(emptyList(), page.soFar.filterNot { it.agrees })
        }

    @Test
    fun `a sacrifice total that is wrong is shown on its payslip`() =
        payLedger {
            val may = Sacrifice(2, "SS-Harbour Life Employee", "200.00", "2700.00", "230.00", "400.00", "5800.00")
            slips(APRIL, may)
            val page = page(may)
            assertEquals(listOf(GIVEN_UP), page.soFar.filterNot { it.agrees }.map { it.figure })
            assertTrue(page.verdicts.any { GIVEN_UP in it.says })
        }

    @Test
    fun `a filled payslip keeps what was given up in both its figures`() =
        payLedger {
            val june = Sacrifice(3, "SS-Harbour Life Employee", "200.00", "2700.00", "300.00", "600.00", "8700.00")
            slips(APRIL, june)
            val form = assertNotNull(pages.fillPayslip(SUBJECT, LocalDate(2025, 5, 28)))
            assertEquals(
                "200",
                form.totals
                    .single { it.figure == GIVEN_UP }
                    .wouldBe
                    .toString(),
            )
            save(pages.save(form.takingWouldBe()))
            assertEquals(emptyList(), page(june).soFar.filterNot { it.agrees })
        }
}

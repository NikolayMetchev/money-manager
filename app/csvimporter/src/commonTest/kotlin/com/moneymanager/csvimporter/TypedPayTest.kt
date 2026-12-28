package com.moneymanager.csvimporter

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.ImportRecord
import com.moneymanager.domain.model.LineAccount
import com.moneymanager.domain.model.LineFigure
import com.moneymanager.domain.model.PayPeriod
import com.moneymanager.domain.model.Standing
import com.moneymanager.domain.model.StatedFigure
import com.moneymanager.domain.model.TransactionIdentifier
import com.moneymanager.domain.model.rules.TypedPay
import com.moneymanager.domain.model.rules.TypedPayKind
import com.moneymanager.domain.model.rules.TypedPayLine
import com.moneymanager.domain.model.rules.TypedPayTotal
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant

class TypedPayTest {
    @Test
    fun `a typed payslip reads back every kind of line`() =
        runTest {
            val typed =
                TypedPay(
                    TypedPayKind.PAYSLIP,
                    "Example Limited",
                    "7",
                    LocalDate(2026, 1, 30),
                    lines =
                        listOf(
                            line("-2800", "Example Limited", "Gross pay", "Salary"),
                            line("100", "Harbour Pension", "Gross pay", "SS-Harbour"),
                            line("-50", "Example Limited", "", "Travel expenses"),
                            line("-250", "Example Limited", "", "Employer NI"),
                            line("250", "HMRC", "Employer NI", "Employer NI"),
                            line("220", "HMRC", "Income tax", "Tax"),
                            line("-10", "HMRC", "Income tax", "Tax"),
                            line("2540", "", "", ""),
                        ),
                    totals =
                        listOf(
                            TypedPayTotal(
                                BigDecimal("2460"),
                                "GBP",
                                "HMRC",
                                "Income tax",
                                LocalDate(2025, 4, 6),
                                LocalDate(2026, 1, 30),
                            ),
                        ),
                    month = 10,
                    details = mapOf("Tax code" to "1257L"),
                )
            val record = read(typed.page())
            assertEquals("Payslip Example Limited", record.description)
            assertEquals(setOf(TransactionIdentifier("Payslip", "Example Limited #7 2026-01-30")), record.identifiers)
            assertEquals(PayPeriod(LocalDate(2026, 1, 6), LocalDate(2026, 2, 5), LocalDate(2025, 4, 6)), record.payPeriod)
            assertEquals("Month 10", record.attributes["Pay period"])
            assertEquals("Example Limited #7", record.attributes["Employment"])
            assertEquals("1257L", record.attributes["Tax code"])
            val claimed = record.lines.filter { it.standing == Standing.Claimed }
            assertEquals(
                mapOf("Example Limited" to "-3100", "Harbour Pension" to "100", "HMRC" to "460", null to "2540"),
                claimed.associate { name(it.account) to it.amount.toString() },
            )
            val figures =
                claimed.flatMap { line -> line.figures + line.subLines.flatMap { it.figures } }.map { it.figure }
            assertEquals(listOf("Gross pay", "Gross pay", "Employer NI", "Income tax", "Income tax"), figures)
            val total =
                assertIs<StatedFigure.Total>((record.lines.single { it.standing is Standing.Stated }.standing as Standing.Stated).figure)
            assertEquals(LineFigure("Example Limited #7", "Income tax"), total.figure)
            assertEquals(Instant.parse("2025-04-06T00:00:00Z"), total.from)
        }

    @Test
    fun `a typed line can count towards a second figure`() =
        runTest {
            val given = "Given up for Harbour Pension"
            val typed =
                TypedPay(
                    TypedPayKind.PAYSLIP,
                    "Example Limited",
                    "7",
                    LocalDate(2026, 1, 30),
                    lines =
                        listOf(
                            line("-2800", "Example Limited", "Gross pay", "Salary"),
                            line("100", "Harbour Pension", "Gross pay", "SS-Harbour").copy(also = given),
                            line("2700", "", "", ""),
                        ),
                )
            val lines = read(typed.page()).lines
            val pension = lines.single { name(it.account) == "Harbour Pension" }
            assertEquals(
                listOf("Gross pay", given),
                pension.subLines
                    .flatMap { it.figures }
                    .ifEmpty { pension.figures }
                    .map { it.figure },
            )
        }

    @Test
    fun `a typed P60 states its year with the identifier of a printed one`() =
        runTest {
            val typed =
                TypedPay(
                    TypedPayKind.P60,
                    "Example Limited",
                    "7",
                    LocalDate(2026, 4, 5),
                    totals =
                        listOf(
                            TypedPayTotal(
                                BigDecimal("-31104"),
                                "GBP",
                                "Example Limited",
                                "Taxable pay",
                                LocalDate(2025, 4, 6),
                                LocalDate(2026, 4, 5),
                            ),
                        ),
                    details = mapOf("Tax code" to "1257L", "NI earnings at the lower limit" to "6500"),
                )
            val record = read(typed.page())
            assertEquals(setOf(TransactionIdentifier("P60", "Example Limited #7 2026")), record.identifiers)
            assertEquals("2026", record.attributes["Tax year end"])
            assertEquals("6500", record.attributes["NI earnings at the lower limit"])
            assertEquals(null, record.payPeriod)
            assertEquals(
                "-31104",
                record.lines
                    .single()
                    .amount
                    .toString(),
            )
        }

    private suspend fun read(page: List<String>): ImportRecord {
        val file = SourceFile("typed.pdf", ByteArray(0), typed = mapOf(0 to page))
        val batch = assertIs<FileReading.Read>(readFile(file, Instant.parse("2026-02-01T00:00:00Z"))).file.batch
        assertTrue(batch.unread.isEmpty(), batch.unread.toString())
        return batch.records.single()
    }

    private fun line(
        amount: String,
        account: String,
        figure: String,
        description: String,
    ) = TypedPayLine(BigDecimal(amount), "GBP", account, figure, description)

    private fun name(account: LineAccount) =
        (account as? LineAccount.Reported)
            ?.record
            ?.names
            ?.firstOrNull()
            ?.value
}

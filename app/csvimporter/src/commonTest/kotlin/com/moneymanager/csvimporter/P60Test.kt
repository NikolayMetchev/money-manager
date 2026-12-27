package com.moneymanager.csvimporter

import com.moneymanager.domain.model.Standing
import com.moneymanager.domain.model.StatedFigure
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant

class P60Test {
    @Test
    fun `the year certificate reports totals without moving any money`() =
        runTest {
            val lines =
                listOf(
                    "P60 End of Year Certificate 2024-25",
                    "Tax Year to 5 April 2025",
                    "PayAsYouEarn",
                    "Example Widgets Limited",
                    "QQ 12 34 56 C                   4711/A0K1",
                    "A                  6396                6000              36000           4500.25",
                    "Total for year                                                90000.00                28000.50",
                    "Final Tax Code                                                   1257L",
                )
            val result =
                assertIs<FileReading.Read>(
                    readFile(SourceFile("p60.pdf", ByteArray(0), typed = mapOf(0 to lines)), NOW),
                )
            val record =
                result.file.batch.records
                    .single()
            assertTrue(
                result.file.batch.unread
                    .isEmpty(),
            )
            assertTrue(record.lines.all { it.standing is Standing.Stated })
            val totals =
                record.lines.associate { line ->
                    val total = assertIs<StatedFigure.Total>(assertIs<Standing.Stated>(line.standing).figure)
                    assertEquals(Instant.parse("2024-04-06T00:00:00Z"), total.from)
                    assertEquals(Instant.parse("2025-04-05T00:00:00Z"), total.to)
                    total.figure.figure to line.amount.toString()
                }
            assertEquals(mapOf("Taxable pay" to "-90000", "Income tax" to "28000.5", "National Insurance" to "4500.25"), totals)
        }

    @Test
    fun `an older certificate prints its year in the footer and uses a clearly separated decimal comma`() =
        runTest {
            val lines =
                listOf(
                    "P60 End of Year Certificate",
                    "PayAsYouEarn",
                    "Example Widgets Limited",
                    "QQ 12 34 56 C  4711/A0K1",
                    "Total for year  90000,00  28000,50",
                    "P60 (substitute) (1999 to 2000)",
                )
            val result = assertIs<FileReading.Read>(readFile(SourceFile("p60.pdf", ByteArray(0), typed = mapOf(0 to lines)), NOW))
            assertTrue(
                result.file.batch.unread
                    .isEmpty(),
            )
            val totals =
                result.file.batch.records
                    .single()
                    .lines
            assertEquals(listOf("-90000", "28000.5"), totals.map { it.amount.toString() })
        }

    @Test
    fun `zero tax in an annual certificate is a stated total`() =
        runTest {
            val text =
                listOf(
                    "P60 End of Year Certificate 2024-25",
                    "Tax Year to 5 April 2025",
                    "PayAsYouEarn",
                    "Example Widgets Limited",
                    "QQ 12 34 56 C   4711/A0K1",
                    "Total for year   9000.00   0.00",
                )
            val file = SourceFile("p60.pdf", ByteArray(0), typed = mapOf(0 to text))
            val batch = assertIs<FileReading.Read>(readFile(file, NOW)).file.batch
            assertTrue(batch.unread.isEmpty())
            val totals =
                batch.records.single().lines.associate { line ->
                    val stated = assertIs<Standing.Stated>(line.standing)
                    assertIs<StatedFigure.Total>(stated.figure).figure.figure to line.amount.toString()
                }
            assertEquals(mapOf("Taxable pay" to "-9000", "Income tax" to "0"), totals)
        }

    private companion object {
        val NOW = Instant.parse("2025-05-01T00:00:00Z")
    }
}

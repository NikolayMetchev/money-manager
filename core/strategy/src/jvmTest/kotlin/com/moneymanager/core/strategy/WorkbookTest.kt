package com.moneymanager.core.strategy

import com.moneymanager.core.model.SourceRow
import kotlinx.coroutines.test.runTest
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant

class WorkbookTest {
    private val workbook =
        ByteArrayOutputStream().use { out ->
            XSSFWorkbook().use { book ->
                fun sheet(
                    name: String,
                    vararg rows: List<String>,
                ) {
                    val sheet = book.createSheet(name)
                    rows.forEachIndexed { r, values ->
                        val row = sheet.createRow(r)
                        values.forEachIndexed { c, value -> row.createCell(c).setCellValue(value) }
                    }
                }
                sheet("Transactions", listOf("Date", "Amount"), listOf("2024-01-01", "-10.00"))
                sheet("Other", listOf("Value"), listOf("12.00"))
                book.write(out)
            }
            out.toByteArray()
        }

    private val payment = """"lines": { "own": { "is": "own", "account": { "name": "Bank" }, "asset": { "currency": "GBP" }, "amount": "{%s}" },
                                         "other": { "is": "claimed" } }"""

    private fun strategy(
        columns: List<String>,
        sheet: String?,
        amount: String,
    ) = StrategyJson.read(
        """{ "name": "Book", "recognise": { "kind": "excel", "columns": [${columns.joinToString { "\"$it\"" }}]${sheet?.let {
            """, "sheet": "$it""""
        }.orEmpty()} },
             "rules": [{ "then": { "time": { "read": "2024-01-01", "formats": ["yyyy-MM-dd"] }, ${payment.replace("%s", amount)} } }] }""",
    )

    @Test
    fun `every sheet of a workbook is kept and the strategy reads the sheet it fits`() =
        runTest {
            val reading = readFile(SourceFile("book.xlsx", workbook), NOW, listOf(strategy(listOf("Date", "Amount"), null, "Amount")))
            val file = assertIs<FileReading.Read>(reading).file
            assertTrue(file.original.contentEquals(workbook))
            assertEquals(listOf("Transactions", "Other"), file.sheets.values.map { it.name })
            assertEquals(listOf("12.00"), file.rows[SourceRow(1, 1)])
            assertEquals(
                setOf(SourceRow(0, 1)),
                file.batch.records
                    .single()
                    .lines
                    .flatMap { it.rows }
                    .toSet(),
            )
        }

    @Test
    fun `a strategy that names a sheet reads that sheet`() =
        runTest {
            val reading = readFile(SourceFile("book.xlsx", workbook), NOW, listOf(strategy(listOf("Value"), "Other", "Value")))
            val record =
                assertIs<FileReading.Read>(reading)
                    .file.batch.records
                    .single()
            assertEquals(setOf(SourceRow(1, 1)), record.lines.flatMap { it.rows }.toSet())
            assertEquals(listOf(null to "-12", "Bank" to "12"), record.amounts())
        }

    private companion object {
        val NOW = Instant.parse("2026-12-19T00:00:00Z")
    }
}

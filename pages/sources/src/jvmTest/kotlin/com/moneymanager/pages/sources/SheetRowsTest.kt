package com.moneymanager.pages.sources

import com.moneymanager.core.strategy.SourceFile
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals

private fun workbook(): ByteArray =
    ByteArrayOutputStream().use { out ->
        XSSFWorkbook().use { book ->
            for ([name, what] in listOf("Current" to "Coffee", "Savings" to "Interest")) {
                val sheet = book.createSheet(name)
                for ([index, values] in listOf(listOf("Date", "What"), listOf("2026-05-01", what)).withIndex()) {
                    val row = sheet.createRow(index)
                    values.forEachIndexed { column, value -> row.createCell(column).setCellValue(value) }
                }
            }
            book.write(out)
        }
        out.toByteArray()
    }

class SheetRowsTest {
    @Test
    fun `a workbook is looked at a sheet at a time`() =
        sources {
            report { runs.addFiles(listOf(SourceFile("book.xlsx", workbook()))) }.dismiss.run()
            val file =
                pages
                    .list()
                    .sources
                    .single()
                    .id

            val first = pages.fileRows(file, 10)
            val second = pages.fileRows(file, 10, sheet = 1)

            assertEquals(listOf("Current", "Savings"), first.sheets.map { it.name })
            assertEquals(listOf("Coffee"), first.rows.drop(1).map { it.cells.getValue(1) })
            assertEquals(listOf("Interest"), second.rows.drop(1).map { it.cells.getValue(1) })
        }
}

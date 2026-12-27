package com.moneymanager.presenter.imports

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.query.RowPosition
import com.moneymanager.query.SourceKind
import com.moneymanager.query.SourceSpot
import com.moneymanager.sampledata.SampleSize
import com.moneymanager.sampledata.generateSampleData
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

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

private val NOW = Instant.parse("2026-12-20T00:00:00Z")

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
            val last = second.rows.last().position
            val later = pages.fileRows(file, 10, sheet = 1, after = last.row - 1)
            assertEquals(listOf(last), later.rows.map { it.position })
        }

    @Test
    fun `an item of a download is found by its place and by its count in the response`() =
        sources {
            generateSampleData(ledger.database, SampleSize(0), seed = 1, now = NOW)
            val download =
                pages
                    .list()
                    .sources
                    .first { it.kind == SourceKind.DOWNLOAD }
                    .id
            val items = pages.items(download, 100)
            val item = items.last()

            assertEquals(items.size - 1, pages.itemIndex(download, SourceSpot.Item(item.requestId, item.path)))
            val responses =
                ledger.database.read.downloadsQueries
                    .requestIds(download)
                    .awaitAsList()
            val response = responses.indexOf(items.first().requestId).toLong()
            assertEquals(0, pages.itemIndex(download, SourceSpot.Row(RowPosition(response, 0))))
            assertNull(pages.itemIndex(download, SourceSpot.Row(RowPosition(response, 1000))))
            assertEquals(listOf(item), pages.items(download, 100, skip = items.size - 1))
        }
}

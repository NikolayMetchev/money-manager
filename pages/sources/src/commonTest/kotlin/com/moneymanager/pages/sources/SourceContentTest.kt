package com.moneymanager.pages.sources

import com.moneymanager.core.queries.RowFilter
import com.moneymanager.core.queries.SourceKind
import com.moneymanager.core.sampledata.SampleSize
import com.moneymanager.core.sampledata.generateSampleData
import com.moneymanager.core.strategy.DownloadFile
import com.moneymanager.core.strategy.SourceFile
import com.moneymanager.core.strategy.StrategyFiles
import com.moneymanager.core.strategy.StrategyJson
import com.moneymanager.core.strategy.builtInStrategies
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val NOW = Instant.parse("2026-12-20T00:00:00Z")

/** Three rows that no strategy reads: a blank value and a value twice. */
private val EXPENSES =
    SourceFile(
        "expenses.csv",
        """
        Date,What,Currency,Amount
        2026-05-01,Coffee,GBP,3.00
        2026-05-02,Rent,GBP,900.00
        2026-05-03,Coffee,EUR,4.50
        2026-05-04,,USD,7.00
        """.trimIndent().encodeToByteArray(),
    )

private suspend fun Sources.keptExpenses(): Long {
    report { runs.addFiles(listOf(EXPENSES)) }.dismiss.run()
    return pages
        .list()
        .sources
        .single { it.name == EXPENSES.name }
        .id
}

private suspend fun Sources.added(file: SourceFile): Long {
    val view = report { runs.addFiles(listOf(file)) }
    report { view.confirm.press() }
    runs.dismiss()
    return pages
        .list()
        .sources
        .single { it.name == file.name }
        .id
}

private fun FileRows.cells(column: String): List<String> {
    val number = columns.single { it.name == column }.number
    return rows.map { it.cells[number].orEmpty() }
}

private suspend fun Sources.download(): Long {
    generateSampleData(ledger.database, SampleSize(0), seed = 1, now = NOW)
    return pages
        .list()
        .sources
        .single { it.kind == SourceKind.DOWNLOAD }
        .id
}

class SourceContentTest {
    @Test
    fun `the rows of a file are under its columns and the date and the amount stay`() =
        sources {
            val file = added(SAVINGS)
            val rows = pages.fileRows(file, 10)

            assertEquals(
                listOf("TransactionDate", "Description", "Value", "AccountBalance", "AccountName", "AccountNumber"),
                rows.columns.map { it.name },
            )
            assertEquals(listOf("TransactionDate", "Value"), rows.columns.filter { it.pinned }.map { it.name })
            assertTrue(rows.columns.single { it.name == "Value" }.atEnd)
            assertEquals(listOf("Opening deposit", "Interest"), rows.cells("Description"))
            assertEquals(1, pages.fileRows(file, 1).rows.size)
            assertTrue(pages.fileRows(file, 1).more)
        }

    @Test
    fun `the values of a column are offered in order with the empty one`() =
        sources {
            val file = added(SAVINGS)
            val column =
                pages
                    .fileRows(file, 10)
                    .columns
                    .single { it.name == "Description" }
                    .number

            assertEquals(listOf("Interest", "Opening deposit"), pages.columnValues(file, 0, column, "", 50))
            assertEquals(listOf("Interest"), pages.columnValues(file, 0, column, "inter", 50))
        }

    @Test
    fun `ticked values narrow by each column and the empty one can be ticked`() =
        sources {
            val file = added(SPENDING)
            val columns = pages.fileRows(file, 10).columns.associate { it.name to it.number }
            val what = columns.getValue("Description")
            val balance = columns.getValue("AccountBalance")

            assertEquals(listOf("", "Coffee", "Rent"), pages.columnValues(file, 0, what, "", 50))
            val either = ticked(ticked(emptyMap(), what, "Coffee"), what, "Rent")
            assertEquals(listOf("Coffee", "Rent", "Coffee"), pages.fileRows(file, 10, values = either).cells("Description"))
            assertEquals(3, pages.fileRows(file, 10, RowFilter.PAYMENT, values = either).rows.size)
            assertEquals(0, pages.fileRows(file, 10, RowFilter.UNREAD, values = either).rows.size)
            val both = ticked(ticked(emptyMap(), what, "Coffee"), balance, "88.00")
            assertEquals(listOf("88.00"), pages.fileRows(file, 10, values = both).cells("AccountBalance"))
            assertEquals(listOf(""), pages.fileRows(file, 10, values = ticked(emptyMap(), what, "")).cells("Description"))
            assertEquals(emptyMap(), ticked(ticked(emptyMap(), what, "Coffee"), what, "Coffee"))
        }

    @Test
    fun `a file that nothing reads is under numbered columns and can be narrowed too`() =
        sources {
            val file = keptExpenses()

            val rows = pages.fileRows(file, 10, values = mapOf(1L to setOf("Coffee")))

            assertEquals(listOf("Column 1", "Column 2", "Column 3", "Column 4"), rows.columns.map { it.name })
            assertEquals(listOf("3.00", "4.50"), rows.cells("Column 4"))
            assertEquals(listOf("", "Coffee", "Rent", "What"), pages.columnValues(file, 0, 1, "", 50))
        }

    @Test
    fun `the items of a download say what became of each`() =
        sources {
            val download = download()

            assertEquals(listOf(ContentView.ITEMS, ContentView.REQUESTS), pages.views(download))
            val items = pages.items(download, 10)
            val payment = items.single { "tx_api_1" in it.says }
            assertEquals("A payment", payment.became)
            assertNotNull(payment.transaction)
            // The list of accounts only says what to ask next, so it holds no item.
            assertEquals(setOf("transactions"), items.mapTo(mutableSetOf()) { it.request })
            assertEquals(listOf(payment), pages.items(download, 10, RowFilter.PAYMENT))
            assertEquals(listOf(payment), pages.items(download, 10, words = "landlord"))
        }

    @Test
    fun `a source is exported as it came`() =
        sources {
            val file = added(SAVINGS)

            val exported = pages.exported(listOf(file)).single()

            assertEquals("savings.csv", exported.name)
            assertContentEquals(SAVINGS.bytes, exported.bytes)
        }

    @Test
    fun `a download is saved as a file and added again elsewhere`() =
        sources {
            val exported = pages.exported(listOf(download())).single()
            assertTrue(exported.name.startsWith("Monzo joint ") && exported.name.endsWith(".download.json"), exported.name)
            val file = assertNotNull(DownloadFile.read(exported.bytes.decodeToString()))
            assertEquals("Monzo", file.strategy)

            sources {
                StrategyFiles(ledger.database).add(StrategyJson.write(builtInStrategies.single { it.name == "Monzo" }))
                val view = report { runs.addFiles(listOf(SourceFile(exported.name, exported.bytes))) }
                report { view.confirm.press() }

                val added = pages.list().sources.single()
                assertEquals(SourceKind.DOWNLOAD, added.kind)
                assertEquals("Monzo joint", added.name)
                assertEquals("A payment", pages.items(added.id, 10).single { "tx_api_1" in it.says }.became)
            }
        }

    @Test
    fun `a download file of a strategy that is not here says so`() =
        sources {
            val exported = pages.exported(listOf(download())).single()

            sources {
                val view = report { runs.addFiles(listOf(SourceFile(exported.name, exported.bytes))) }

                assertTrue("Monzo" in view.toString(), view.toString())
                assertTrue(pages.list().sources.isEmpty())
            }
        }
}

private val SPENDING =
    statement(
        "spending.csv",
        "20260501,Coffee,-3.00,97.00,Saver,10000001",
        "20260502,Rent,-5.00,92.00,Saver,10000001",
        "20260503,Coffee,-4.00,88.00,Saver,10000001",
        "20260504,,-7.00,81.00,Saver,10000001",
    )

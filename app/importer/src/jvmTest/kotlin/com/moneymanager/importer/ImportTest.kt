package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.foreignKeyProblems
import com.moneymanager.database.integrityProblems
import com.moneymanager.database.sql.schema.MoneyManagerDatabase
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.AssetRecord
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.ImportBatch
import com.moneymanager.domain.model.ImportLine
import com.moneymanager.domain.model.ImportRecord
import com.moneymanager.domain.model.LineAccount
import com.moneymanager.domain.model.Place
import com.moneymanager.domain.model.Reading
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.Standing
import com.moneymanager.domain.model.Unread
import com.moneymanager.importengineapi.DatabaseRow
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.PdfContent
import com.moneymanager.importengineapi.PdfLineAddress
import com.moneymanager.importengineapi.PdfLineBox
import com.moneymanager.importengineapi.PdfMethod
import com.moneymanager.importengineapi.PdfPageContent
import com.moneymanager.importengineapi.PdfTextLine
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importengineapi.SheetContent
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

class ImportTest {
    @Test
    fun `source attributes reach the transaction without affecting its balance`() =
        runTest {
            JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { driver ->
                driver.execute(null, "PRAGMA foreign_keys = ON", 0)
                MoneyManagerDatabase.Schema.create(driver).await()
                val database = LedgerDatabase(driver)
                val input = file("Monzo", "Marcus", "-25")
                val batch =
                    input.batch.copy(
                        records = input.batch.records.map { it.copy(attributes = mapOf("Bank's category" to "Shopping")) },
                    )
                val attributed = FileBatch(input.fileName, input.rows, batch, input.original)
                assertTrue(database.applyRequest(ImportRequest(listOf(attributed), TIME)).changed)
                val transaction =
                    database.read.ledgerQueries
                        .matchedRecords()
                        .awaitAsOne()
                        .transaction_id
                val attribute =
                    database.read.attributesQueries
                        .transactionAttributes(transaction)
                        .awaitAsOne()
                assertEquals("Bank's category", attribute.type)
                assertEquals("Shopping", attribute.value_)
                assertEquals(
                    2,
                    database.read.ledgerQueries
                        .transactionLegs(transaction)
                        .awaitAsList()
                        .size,
                )
                assertTrue((database.integrityProblems() + foreignKeyProblems(driver)).isEmpty())
            }
        }

    @Test
    fun `PDF cells and SQLite rows keep original content and provenance`() =
        runTest {
            JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { driver ->
                driver.execute(null, "PRAGMA foreign_keys = ON", 0)
                MoneyManagerDatabase.Schema.create(driver).await()
                val database = LedgerDatabase(driver)
                val pdf = file("PDF account", "Shop", "-25")
                val pdfBytes = byteArrayOf(1, 2, 3)
                val pdfFile =
                    FileBatch(
                        "statement.pdf",
                        pdf.rows + (SourceRow(0, 2) to listOf("skipped")),
                        pdf.batch,
                        pdfBytes,
                        sheets = mapOf(0 to SheetContent("Statement", listOf("Amount"))),
                        pdf =
                            PdfContent(
                                listOf(
                                    PdfPageContent(PdfMethod.OCR, "OCR 1.0", listOf(PdfTextLine("-25", PdfLineBox(10, 20, 30, 40)))),
                                    PdfPageContent(PdfMethod.TYPED, null, listOf(PdfTextLine("Typed"))),
                                    PdfPageContent(PdfMethod.PARSED, "Parser 1.0", listOf(PdfTextLine("Parsed"))),
                                ),
                                mapOf(Place.Cell(0, 1, 0) to PdfLineAddress(0, 0)),
                            ),
                    )
                val sqlite = file("SQLite account", "Shop", "-10")
                val sqliteBytes = byteArrayOf(4, 5, 6)
                val originalRows = setOf(DatabaseRow("transactions", "1"), DatabaseRow("splits", "2"))
                val workbook =
                    FileBatch(
                        "ledger.sqlite",
                        sqlite.rows,
                        sqlite.batch,
                        sqliteBytes,
                        sheets = mapOf(0 to SheetContent("Transactions", listOf("Amount")), 1 to SheetContent("Accounts", emptyList())),
                        databaseRows = mapOf(SourceRow(0, 1) to originalRows),
                    )
                assertTrue(database.previewRequest(ImportRequest(listOf(pdfFile, workbook), TIME)).confirm().changed)
                val files = database.read.filesQueries
                val testFiles = database.testReads.sourceReadsQueries
                val pdfSource = files.fileByChecksum(pdf.batch.source.value).awaitAsOne()
                assertContentEquals(pdfBytes, files.originalFile(pdfSource).awaitAsOne())
                val reading = files.readings(pdfSource).awaitAsOne()
                assertEquals(reading, files.pdfSheetReading(pdfSource, 0).awaitAsOne())
                assertEquals(listOf("OCR", "TYPED", "PARSED"), files.pdfPages(reading).awaitAsList().map { it.method })
                assertEquals(
                    "OCR 1.0",
                    files
                        .pdfPages(reading)
                        .awaitAsList()
                        .first()
                        .tool,
                )
                val origin = testFiles.pdfOriginOfCell(pdfSource, 0, 1, 0).awaitAsOne()
                assertEquals("-25", origin.text)
                assertEquals(10L, origin.left_edge)
                val rows = files.rowResults(pdfSource).awaitAsList()
                assertEquals(listOf(1L, 2L), rows.map { it.row_number })
                assertEquals(listOf(true, false), rows.map { it.imported })
                val sqliteSource = files.fileByChecksum(sqlite.batch.source.value).awaitAsOne()
                assertContentEquals(sqliteBytes, files.originalFile(sqliteSource).awaitAsOne())
                assertEquals(listOf("Transactions", "Accounts"), files.sheets(sqliteSource).awaitAsList().map { it.name })
                assertEquals("Amount", files.columns(sqliteSource, 0).awaitAsOne().name)
                assertEquals(
                    originalRows,
                    testFiles
                        .databaseRows(sqliteSource, 0, 1)
                        .awaitAsList()
                        .map { DatabaseRow(it.table_name, it.row_key) }
                        .toSet(),
                )
                assertTrue((database.integrityProblems() + foreignKeyProblems(driver)).isEmpty())
            }
        }

    @Test
    fun `an intervening import makes a preview stale`() =
        runTest {
            JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { driver ->
                driver.execute(null, "PRAGMA foreign_keys = ON", 0)
                MoneyManagerDatabase.Schema.create(driver).await()
                val database = LedgerDatabase(driver)
                val preview = database.previewRequest(ImportRequest(listOf(file("Monzo", "Marcus", "-25")), TIME))
                assertEquals(RequestStatus.READY, preview.report.status)
                assertEquals(1, preview.report.transactionsMade.size)
                assertTrue(
                    database.testReads.ledgerReadsQueries
                        .allLegs()
                        .awaitAsList()
                        .isEmpty(),
                )
                assertTrue(database.applyRequest(ImportRequest(listOf(file("Savings", "Shop", "-10")), TIME)).changed)
                val mark =
                    database.read.ledgerQueries
                        .mark()
                        .awaitAsOne()
                assertEquals(RequestStatus.STALE, preview.confirm().status)
                assertEquals(
                    mark,
                    database.read.ledgerQueries
                        .mark()
                        .awaitAsOne(),
                )
                assertEquals(
                    listOf("Savings"),
                    database.testReads.ledgerReadsQueries
                        .knownFiles()
                        .awaitAsList(),
                )
                assertTrue((database.integrityProblems() + foreignKeyProblems(driver)).isEmpty())
            }
        }

    @Test
    fun `conflicting and invalid batches fail before writes but unread rows are saved`() =
        runTest {
            JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { driver ->
                driver.execute(null, "PRAGMA foreign_keys = ON", 0)
                MoneyManagerDatabase.Schema.create(driver).await()
                val database = LedgerDatabase(driver)
                val initial =
                    database.read.ledgerQueries
                        .mark()
                        .awaitAsOne()
                val file = file("Monzo", "Marcus", "-25")
                val invalid = FileBatch(file.fileName, emptyMap(), file.batch, file.original)
                val conflicting = database.applyRequest(ImportRequest(listOf(file, file), TIME))
                assertEquals(RequestStatus.REFUSED, conflicting.status)
                assertEquals(listOf("Conflicting actions for one source"), conflicting.problems)
                assertEquals(RequestStatus.REFUSED, database.applyRequest(ImportRequest(listOf(invalid), TIME)).status)
                assertEquals(
                    initial,
                    database.read.ledgerQueries
                        .mark()
                        .awaitAsOne(),
                )
                assertTrue(
                    database.read.ledgerQueries
                        .changes()
                        .awaitAsList()
                        .isEmpty(),
                )

                val unreadRow = SourceRow(0, 2)
                val unread =
                    FileBatch(
                        file.fileName,
                        file.rows + (unreadRow to listOf("broken")),
                        file.batch.copy(unread = listOf(Unread(unreadRow, "Invalid amount"))),
                        file.original,
                    )
                assertTrue(database.applyRequest(ImportRequest(listOf(unread), TIME)).changed)
                val source =
                    database.read.filesQueries
                        .fileByChecksum(file.batch.source.value)
                        .awaitAsOne()
                val rows =
                    database.read.filesQueries
                        .rowResults(source)
                        .awaitAsList()
                assertEquals("Invalid amount", rows.single { it.row_number == 2L }.reason)
                assertEquals(
                    2,
                    database.testReads.ledgerReadsQueries
                        .allLegs()
                        .awaitAsList()
                        .size,
                )
                assertTrue((database.integrityProblems() + foreignKeyProblems(driver)).isEmpty())
            }
        }

    @Test
    fun `a failed write and a repeated request leave balances history and mark alone`() =
        runTest {
            JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { driver ->
                driver.execute(null, "PRAGMA foreign_keys = ON", 0)
                MoneyManagerDatabase.Schema.create(driver).await()
                val database = LedgerDatabase(driver)
                val queries = database.read.ledgerQueries
                val testQueries = database.testReads.ledgerReadsQueries
                val initial = queries.mark().awaitAsOne()
                val request =
                    ImportRequest(listOf(file("Account 40005678", "Marcus", "-25.00"), file("Marcus", "Account 40005678", "25.00")), TIME)

                // Abort after the first file has already written its source, rows and records.
                driver.execute(
                    null,
                    "CREATE TRIGGER fail_marcus BEFORE INSERT ON source_file WHEN NEW.name = 'Marcus.csv' " +
                        "BEGIN SELECT RAISE(ABORT, 'test failure'); END",
                    0,
                )
                assertFails { database.applyRequest(request).changed }
                assertEquals(initial, queries.mark().awaitAsOne())
                assertTrue(testQueries.knownFiles().awaitAsList().isEmpty())
                assertTrue(testQueries.allLegs().awaitAsList().isEmpty())
                assertTrue(queries.changes().awaitAsList().isEmpty())

                driver.execute(null, "DROP TRIGGER fail_marcus", 0)
                assertTrue(database.applyRequest(request).changed)
                val mark = queries.mark().awaitAsOne()
                val legs = testQueries.allLegs().awaitAsList()
                val changes = queries.changes().awaitAsList()
                assertNotEquals(initial, mark)
                assertEquals(1, changes.size)
                val expected = mapOf("Marcus" to BigDecimal("25.00"), "Account 40005678" to BigDecimal("-25.00"))
                assertEquals(expected.keys, legs.map { it.account }.toSet())
                assertEquals(expected.size, legs.size)
                for (leg in legs) assertEquals(0, expected.getValue(leg.account).compareTo(BigDecimal(leg.amount)))
                assertEquals(2, queries.matchedRecords().awaitAsList().size)

                assertFalse(database.applyRequest(request).changed)
                assertEquals(mark, queries.mark().awaitAsOne())
                assertEquals(changes, queries.changes().awaitAsList())
                assertEquals(legs, testQueries.allLegs().awaitAsList())
                assertTrue((database.integrityProblems() + foreignKeyProblems(driver)).isEmpty())
            }
        }
}

internal val TIME = Instant.parse("2026-12-01T00:00:00Z").onTestDevice()

internal fun file(
    account: String,
    counterparty: String,
    amountText: String,
): FileBatch {
    val row = SourceRow(0, 1)
    val asset = AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode("GBP"))))
    val amount = BigDecimal(amountText)

    fun line(
        standing: Standing,
        name: String,
        value: BigDecimal,
    ): ImportLine =
        ImportLine(
            standing,
            LineAccount.Reported(AccountRecord(listOf(Fact(name)), emptyList())),
            asset,
            value,
            setOf(row),
            listOf(Place.Cell(0, 1, 0)),
        )
    val record =
        ImportRecord(
            EventTime.DateOnly(LocalDate(2026, 12, 1)),
            "Transfer",
            lines = listOf(line(Standing.Own, account, amount), line(Standing.Claimed, counterparty, -amount)),
        )
    return FileBatch(
        "$account.csv",
        mapOf(row to listOf(amountText)),
        ImportBatch(SourceKey(account), producedAt = TIME.time, reading = Reading(account), records = listOf(record)),
        amountText.encodeToByteArray(),
    )
}

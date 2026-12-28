package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.integrityProblems
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.domain.model.Place
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.TransactionIdentifier
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.PdfContent
import com.moneymanager.importengineapi.PdfLineAddress
import com.moneymanager.importengineapi.PdfMethod
import com.moneymanager.importengineapi.PdfPageContent
import com.moneymanager.importengineapi.PdfTextLine
import com.moneymanager.importengineapi.SourceChange
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SourceLifecycleTest {
    @Test
    fun `a new description retains the record and amount decision`() =
        runTest {
            withInMemoryLedger { database ->
                val original = file("Monzo", "Marcus", "-25")
                assertTrue(database.applyRequest(ImportRequest(listOf(original), TIME)).changed)
                val ledger = database.read.ledgerQueries
                val match = ledger.matchedRecords().awaitAsOne()
                val lines = ledger.recordLines(match.record_id).awaitAsList().map { it.id }
                val line = lines.first()
                val decision = database.correctAmounts(mapOf(line to BigDecimal("-26"), lines.last() to BigDecimal("26")), TIME).first()
                val updated =
                    FileBatch(
                        original.fileName,
                        original.rows,
                        original.batch.copy(records = original.batch.records.map { it.copy(description = "New description") }),
                        original.original,
                    )
                assertTrue(database.applyRequest(ImportRequest(listOf(updated), TIME)).changed)
                assertEquals(match, ledger.matchedRecords().awaitAsOne())
                assertEquals("New description", ledger.transactionRecords(match.transaction_id).awaitAsOne().description)
                assertEquals(
                    decision,
                    database.testReads.decisionReadsQueries
                        .amountCorrectionsForLine(line)
                        .awaitAsOne()
                        .decision_id,
                )
                assertTrue(
                    database.read.decisionsQueries
                        .decisionsForReview()
                        .awaitAsList()
                        .isEmpty(),
                )
                assertTrue(
                    database.read.decisionsQueries
                        .transactionVersions(match.transaction_id)
                        .awaitAsList()
                        .any { it.content.contains("Transfer") },
                )
                assertFalse(database.applyRequest(ImportRequest(listOf(updated), TIME)).changed)
                assertTrue(database.integrityProblems().isEmpty())
            }
        }

    @Test
    fun `a new PDF reading pairs by identifier and leaves a shifted correction for review`() =
        runTest {
            withInMemoryLedger { database ->
                val original = file("Monzo", "Marcus", "-25")
                val payment = original.batch.records.single()

                fun reading(
                    firstRow: Int,
                    reverse: Boolean,
                ): FileBatch {
                    val records =
                        listOf("A", "B").let { if (reverse) it.reversed() else it }.mapIndexed { index, identifier ->
                            val row = firstRow + index
                            payment.copy(
                                identifiers = setOf(TransactionIdentifier("Reference", identifier)),
                                lines =
                                    payment.lines.map {
                                        it.copy(rows = setOf(SourceRow(0, row)), places = listOf(Place.Cell(0, row, 0)))
                                    },
                            )
                        }
                    val rows = records.flatMap { it.lines.flatMap { line -> line.rows } }.distinct().associateWith { listOf("-25") }
                    val pdf =
                        PdfContent(
                            listOf(PdfPageContent(PdfMethod.OCR, "OCR 1", List(firstRow + 2) { PdfTextLine("-25") })),
                            rows.keys.associate { Place.Cell(it.sheet, it.row, 0) to PdfLineAddress(0, it.row) },
                        )
                    return FileBatch("statement.pdf", rows, original.batch.copy(records = records), original.original, pdf = pdf)
                }
                assertTrue(database.applyRequest(ImportRequest(listOf(reading(0, false)), TIME)).changed)
                val ledger = database.read.ledgerQueries

                fun identifiers() = database.read.matchingEvidenceQueries.allIdentifiers()
                val before = identifiers().awaitAsList().associate { it.identifier_value to it.record_id }
                val lines = ledger.recordLines(before.getValue("A")).awaitAsList().map { it.id }
                val decisions =
                    database.correctAmounts(mapOf(lines.first() to BigDecimal("-26"), lines.last() to BigDecimal("26")), TIME)
                assertTrue(database.applyRequest(ImportRequest(listOf(reading(2, true)), TIME)).changed)
                assertEquals(before, identifiers().awaitAsList().associate { it.identifier_value to it.record_id })
                assertEquals(
                    decisions.toSet(),
                    database.read.decisionsQueries
                        .decisionsForReview()
                        .awaitAsList()
                        .map { it.decision_id }
                        .toSet(),
                )
                assertTrue(database.integrityProblems().isEmpty())
            }
        }

    @Test
    fun `an empty reading drops records while leaving the source active`() =
        runTest {
            withInMemoryLedger { database ->
                val original = file("Monzo", "Marcus", "-25")
                assertTrue(database.applyRequest(ImportRequest(listOf(original), TIME)).changed)
                val source =
                    database.read.filesQueries
                        .fileByChecksum(original.batch.source.value)
                        .awaitAsOne()
                val empty = FileBatch(original.fileName, original.rows, original.batch.copy(records = emptyList()), original.original)
                assertTrue(database.applyRequest(ImportRequest(listOf(empty), TIME)).changed)
                assertFalse(
                    database.read.sourceLifecycleQueries
                        .isSourceRemoved(source)
                        .awaitAsOne(),
                )
                assertTrue(
                    database.read.ledgerQueries
                        .sourceRecords(source)
                        .awaitAsList()
                        .isEmpty(),
                )
                assertTrue(
                    database.testReads.ledgerReadsQueries
                        .allLegs()
                        .awaitAsList()
                        .isEmpty(),
                )
                assertFalse(database.applyRequest(ImportRequest(listOf(empty), TIME)).changed)
                assertTrue(database.integrityProblems().isEmpty())
            }
        }

    @Test
    fun `a file can be removed restored and erased from stored records`() =
        runTest {
            withInMemoryLedger { database ->
                val file = file("Monzo", "Marcus", "-25")
                val key = file.batch.source
                assertTrue(database.applyRequest(ImportRequest(listOf(file), TIME)).changed)
                val original =
                    database.testReads.ledgerReadsQueries
                        .allLegs()
                        .awaitAsList()
                val id =
                    database.read.ledgerQueries
                        .matchedRecords()
                        .awaitAsOne()
                        .transaction_id
                assertTrue(database.changeFileSource(key, SourceChange.REMOVE, TIME))
                assertFalse(database.changeFileSource(key, SourceChange.REMOVE, TIME))
                val version =
                    database.read.decisionsQueries
                        .transactionVersions(id)
                        .awaitAsOne()
                assertTrue(version.content.contains("Monzo"))
                assertTrue(version.content.contains("-25"))
                assertTrue(
                    database.testReads.ledgerReadsQueries
                        .allLegs()
                        .awaitAsList()
                        .isEmpty(),
                )
                assertTrue(database.changeFileSource(key, SourceChange.RESTORE, TIME))
                assertEquals(
                    original,
                    database.testReads.ledgerReadsQueries
                        .allLegs()
                        .awaitAsList(),
                )
                assertTrue(database.changeFileSource(key, SourceChange.ERASE, TIME))
                assertFalse(database.changeFileSource(key, SourceChange.RESTORE, TIME))
                assertTrue(
                    database.testReads.decisionReadsQueries
                        .allTransactionVersions()
                        .awaitAsList()
                        .isEmpty(),
                )
                assertTrue(
                    database.testReads.ledgerReadsQueries
                        .knownFiles()
                        .awaitAsList()
                        .isEmpty(),
                )
                assertTrue(
                    database.testReads.ledgerReadsQueries
                        .allLegs()
                        .awaitAsList()
                        .isEmpty(),
                )
                assertTrue(database.integrityProblems().isEmpty())
            }
        }
}

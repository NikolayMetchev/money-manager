package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.core.db.integrityProblems
import com.moneymanager.core.db.withInMemoryLedger
import com.moneymanager.core.model.Place
import com.moneymanager.core.model.SourceRow
import com.moneymanager.core.model.TransactionIdentifier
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
                assertTrue(database.importFiles(ImportRequest(listOf(original), TIME)))
                val ledger = database.ledgerQueries
                val match = ledger.matchedRecords().awaitAsOne()
                val line =
                    ledger
                        .recordLines(match.record_id)
                        .awaitAsList()
                        .first()
                        .id
                ledger.insertChange(TIME.toString())
                val change = ledger.lastId().awaitAsOne()
                database.decisionsQueries.insertDecision(change)
                val decision = ledger.lastId().awaitAsOne()
                database.decisionsQueries.correctAmount(decision, line, "-26")
                val updated =
                    FileBatch(
                        original.fileName,
                        original.rows,
                        original.batch.copy(records = original.batch.records.map { it.copy(description = "New description") }),
                        original.original,
                    )
                assertTrue(database.importFiles(ImportRequest(listOf(updated), TIME)))
                assertEquals(match, ledger.matchedRecords().awaitAsOne())
                assertEquals("New description", ledger.transactionRecords(match.transaction_id).awaitAsOne().description)
                assertEquals(
                    decision,
                    database.decisionsQueries
                        .amountCorrectionsForLine(line)
                        .awaitAsOne()
                        .decision_id,
                )
                assertTrue(
                    database.decisionsQueries
                        .decisionsForReview()
                        .awaitAsList()
                        .isEmpty(),
                )
                assertTrue(
                    database.decisionsQueries
                        .transactionVersions(match.transaction_id)
                        .awaitAsOne()
                        .content
                        .contains("Transfer"),
                )
                assertFalse(database.importFiles(ImportRequest(listOf(updated), TIME)))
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
                assertTrue(database.importFiles(ImportRequest(listOf(reading(0, false)), TIME)))
                val ledger = database.ledgerQueries

                fun identifiers() = database.matchingEvidenceQueries.allIdentifiers()
                val before = identifiers().awaitAsList().associate { it.identifier_value to it.record_id }
                val line =
                    ledger
                        .recordLines(before.getValue("A"))
                        .awaitAsList()
                        .first()
                        .id
                ledger.insertChange(TIME.toString())
                database.decisionsQueries.insertDecision(ledger.lastId().awaitAsOne())
                val decision = ledger.lastId().awaitAsOne()
                database.decisionsQueries.correctAmount(decision, line, "-26")
                assertTrue(database.importFiles(ImportRequest(listOf(reading(2, true)), TIME)))
                assertEquals(before, identifiers().awaitAsList().associate { it.identifier_value to it.record_id })
                assertEquals(
                    decision,
                    database.decisionsQueries
                        .decisionsForReview()
                        .awaitAsOne()
                        .decision_id,
                )
                assertTrue(database.integrityProblems().isEmpty())
            }
        }

    @Test
    fun `an empty reading drops records while leaving the source active`() =
        runTest {
            withInMemoryLedger { database ->
                val original = file("Monzo", "Marcus", "-25")
                assertTrue(database.importFiles(ImportRequest(listOf(original), TIME)))
                val source = database.filesQueries.fileByChecksum(original.batch.source.value).awaitAsOne()
                val empty = FileBatch(original.fileName, original.rows, original.batch.copy(records = emptyList()), original.original)
                assertTrue(database.importFiles(ImportRequest(listOf(empty), TIME)))
                assertFalse(database.sourceLifecycleQueries.isSourceRemoved(source).awaitAsOne())
                assertTrue(
                    database.ledgerQueries
                        .sourceRecords(source)
                        .awaitAsList()
                        .isEmpty(),
                )
                assertTrue(
                    database.ledgerQueries
                        .allLegs()
                        .awaitAsList()
                        .isEmpty(),
                )
                assertFalse(database.importFiles(ImportRequest(listOf(empty), TIME)))
                assertTrue(database.integrityProblems().isEmpty())
            }
        }

    @Test
    fun `a file can be removed restored and erased from stored records`() =
        runTest {
            withInMemoryLedger { database ->
                val file = file("Monzo", "Marcus", "-25")
                val key = file.batch.source
                assertTrue(database.importFiles(ImportRequest(listOf(file), TIME)))
                val original = database.ledgerQueries.allLegs().awaitAsList()
                val id =
                    database.ledgerQueries
                        .matchedRecords()
                        .awaitAsOne()
                        .transaction_id
                assertTrue(database.changeFileSource(key, SourceChange.REMOVE, TIME))
                assertFalse(database.changeFileSource(key, SourceChange.REMOVE, TIME))
                val version = database.decisionsQueries.transactionVersions(id).awaitAsOne()
                assertTrue(version.content.contains("Monzo"))
                assertTrue(version.content.contains("-25"))
                assertTrue(
                    database.ledgerQueries
                        .allLegs()
                        .awaitAsList()
                        .isEmpty(),
                )
                assertTrue(database.changeFileSource(key, SourceChange.RESTORE, TIME))
                assertEquals(original, database.ledgerQueries.allLegs().awaitAsList())
                assertTrue(database.changeFileSource(key, SourceChange.ERASE, TIME))
                assertFalse(database.changeFileSource(key, SourceChange.RESTORE, TIME))
                assertTrue(
                    database.decisionsQueries
                        .allTransactionVersions()
                        .awaitAsList()
                        .isEmpty(),
                )
                assertTrue(
                    database.ledgerQueries
                        .knownFiles()
                        .awaitAsList()
                        .isEmpty(),
                )
                assertTrue(
                    database.ledgerQueries
                        .allLegs()
                        .awaitAsList()
                        .isEmpty(),
                )
                assertTrue(database.integrityProblems().isEmpty())
            }
        }
}

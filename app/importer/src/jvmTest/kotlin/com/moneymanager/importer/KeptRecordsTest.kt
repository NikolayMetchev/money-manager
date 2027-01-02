package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.FileLedgerStore
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.onCopy
import com.moneymanager.database.write
import com.moneymanager.database.writer.write
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.EventTime
import com.moneymanager.importengineapi.AnswerAccount
import com.moneymanager.importengineapi.Edit
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.ImportReport
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importengineapi.SourceChange
import com.moneymanager.importengineapi.TypedLine
import com.moneymanager.importengineapi.TypedRecord
import com.moneymanager.sampledata.SAMPLE_DEVICE
import com.moneymanager.sampledata.SampleSize
import com.moneymanager.sampledata.generateSampleData
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * What is read of the records is kept from one request to the next, as long as nothing that sources said has been written
 * since (see [KeptRecords]). Here it is checked against reading everything, also after writes by another connection.
 */
class KeptRecordsTest {
    private val file = File.createTempFile("kept", ".db").apply { delete() }

    @BeforeTest
    fun compare() {
        KeptRecords.forget()
        NarrowWork.comparedWithWhole = true
    }

    @AfterTest
    fun cleanUp() {
        NarrowWork.comparedWithWhole = false
        file.delete()
    }

    @Test
    fun `edits and decisions and undo leave what sources said as it was and what was read is used again`() =
        onSample { database ->
            val mark = database.sourceMark()
            val [first, second, third] = database.listedEntities(EntityKind.ACCOUNT).map { it.first }
            val record =
                database.read.reportQueries
                    .reportRecords()
                    .awaitAsList()
                    .first()
                    .id
            val line =
                database.read.ledgerQueries
                    .matchingLineAccounts()
                    .awaitAsList()
                    .last()
                    .record_line_id
            val requests =
                listOf(
                    ImportRequest(time = at(1), edits = listOf(Edit.Rename(first, "Renamed"))),
                    ImportRequest(time = at(2), edits = listOf(Edit.Merge(second, third))),
                    ImportRequest(time = at(3), decisions = listOf(RequestDecision.Void(record, "typed twice"))),
                    ImportRequest(time = at(4), decisions = listOf(RequestDecision.CorrectDescription(record, "Said again"))),
                    ImportRequest(time = at(5), decisions = listOf(RequestDecision.CorrectAccount(line, AnswerAccount.New("Other")))),
                )
            for (request in requests) {
                database.saved(request)
                assertEquals(mark, database.sourceMark(), "$request")
                database.assertReadAsWhole()
            }
            database.saved(database.undoRequest(database.changes().last(), at(6)))
            assertEquals(mark, database.sourceMark())
            database.assertReadAsWhole()

            // A record that nothing has touched is the very same one, so it wasn't read again.
            val before = database.baseline()!!.records.associateBy { it.id }
            database.saved(ImportRequest(time = at(7), edits = listOf(Edit.Rename(first, "Renamed twice"))))
            val after = database.baseline()!!.records
            val untouched = after.first { it == before[it.id] }
            assertSame(before[untouched.id], untouched)
        }

    @Test
    fun `after a write of what sources said a record that is as it was is still the very same one`() =
        onSample { database ->
            val before = database.baseline()!!.loaded!!
            database.saved(database.typed(at(1)))
            val after = database.loadRecords(before, onlyChanged = false).records
            assertEquals(before.records.size + 1, after.size)
            val old = before.records.associateBy { it.id }
            for (record in after.filter { it.id in old }) assertSame(old.getValue(record.id), record)
        }

    @Test
    fun `a preview on a copy of the database starts from what was kept and can be saved`() =
        onSample { database ->
            val first = database.listedEntities(EntityKind.ACCOUNT).first().first
            FileLedgerStore().open(file.path).use { ledger ->
                repeat(2) { step ->
                    val request = ImportRequest(time = at(step), edits = listOf(Edit.Rename(first, "Renamed $step")))
                    val recorded = ledger.onCopy { copy -> copy.recording { it.previewRequest(request).report } }
                    assertEquals(RequestStatus.READY, recorded.result.status)
                    assertTrue(ledger.write(recorded.writes))
                }
                ledger.database.assertReadAsWhole()
            }
        }

    @Test
    fun `a write of what sources said by another connection is read`() =
        onSample { database ->
            val kept = database.baseline()!!.records
            assertEquals(kept.size, database.recordsForMatching().size)
            FileLedgerStore().open(file.path).use { other ->
                val elsewhere = other.database
                val record = kept.first()

                suspend fun written(write: suspend () -> Unit) {
                    val mark = database.sourceMark()
                    write()
                    assertNotEquals(mark, database.sourceMark())
                    database.assertReadAsWhole()
                }
                written { elsewhere.write.ledgerQueries.updateRecord(record.date, "Written elsewhere", record.id) }
                written { elsewhere.write.matchingEvidenceQueries.saveWindow(record.id, 7) }
                written { elsewhere.saved(elsewhere.typed(at(1))) }
                val source = elsewhere.saved(elsewhere.typed(at(2))).typedSources.single()
                written { elsewhere.saved(ImportRequest(time = at(3), sourceChanges = mapOf(source to SourceChange.REMOVE))) }
                written { elsewhere.saved(ImportRequest(time = at(4), sourceChanges = mapOf(source to SourceChange.RESTORE))) }
                written { elsewhere.saved(ImportRequest(time = at(5), sourceChanges = mapOf(source to SourceChange.ERASE))) }
            }
        }

    /** A payment that a person types, between two new accounts. */
    private suspend fun LedgerDatabase.typed(time: ChangeStamp): ImportRequest {
        val asset =
            read.entitiesQueries
                .entitiesOfKind("ASSET")
                .awaitAsList()
                .first()
                .id
        val lines =
            listOf(
                TypedLine(AnswerAccount.New("Purse"), asset, BigDecimal("-5")),
                TypedLine(AnswerAccount.New("Stall"), asset, BigDecimal("5")),
            )
        return ImportRequest(time = time, typed = listOf(TypedRecord(EventTime.DateOnly(LocalDate(2026, 12, 1)), "Typed", lines)))
    }

    private suspend fun LedgerDatabase.saved(request: ImportRequest): ImportReport {
        val report = previewRequest(request).confirm()
        assertEquals(RequestStatus.SAVED, report.status, "$request $report")
        return report
    }

    private suspend fun LedgerDatabase.sourceMark(): String = read.sourceMarkQueries.sourceMark().awaitAsOne()

    /** The records that the next request would start from are those that reading everything gives. */
    private suspend fun LedgerDatabase.assertReadAsWhole() {
        assertEquals(recordsForMatching(), baseline()!!.records, "with the source mark ${sourceMark()}")
    }

    private fun onSample(block: suspend (LedgerDatabase) -> Unit) =
        runTest(timeout = 10.minutes) {
            FileLedgerStore().open(file.path).use { ledger ->
                generateSampleData(ledger.database, SampleSize.SMALL, SEED, NOW)
                block(ledger.database)
            }
        }

    private fun at(step: Int) = ChangeStamp(NOW + step.days, SAMPLE_DEVICE)

    private companion object {
        const val SEED = 1254
        val NOW = Instant.parse("2026-12-20T00:00:00Z")
    }
}

package com.moneymanager.presenter.why

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.sql.MoneyManagerDatabase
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
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.requireSaved
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.withTestLedger
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

private val TIME = Instant.parse("2026-12-10T00:00:00Z")
private const val KOINLY = "Koinly"

/** The history of a payment that was copied from a source that only compares. */
class CopiedHistoryTest {
    private fun line(
        account: String,
        amount: String,
        standing: Standing,
    ) = ImportLine(
        standing,
        LineAccount.Reported(AccountRecord(listOf(Fact(account)), emptyList())),
        AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode("GBP")))),
        BigDecimal(amount),
        setOf(SourceRow(0, 1)),
        listOf(Place.Cell(0, 1, 0)),
    )

    private fun file(
        source: String,
        other: String,
        comparison: String? = null,
    ): FileBatch {
        val record =
            ImportRecord(
                EventTime.DateOnly(LocalDate.parse("2026-03-01")),
                "Paid $other",
                lines = listOf(line("Current", "-5", Standing.Own), line(other, "5", Standing.Claimed)),
            )
        val batch = ImportBatch(SourceKey(source), comparison, TIME, Reading(source), records = listOf(record))
        return FileBatch("$source.csv", mapOf(SourceRow(0, 1) to listOf(source)), batch, source.encodeToByteArray())
    }

    private suspend fun MoneyManagerDatabase.histories(pages: WhyPages): List<HistoryLine> =
        ledgerQueries
            .matchedRecords()
            .awaitAsList()
            .map { it.transaction_id }
            .distinct()
            .flatMap { pages.history(it).lines }

    @Test
    fun `a payment counted from a source says so and leads to the row that it copies`() =
        runTest {
            withTestLedger { ledger ->
                val database = ledger.database
                var later = TIME.toEpochMilliseconds()
                val pages = WhyPages(ledger) { Instant.fromEpochMilliseconds(++later).onTestDevice() }
                val files = listOf(file("bank", "Shop"), file("koinly", "Cafe", KOINLY))
                database.applyRequest(ImportRequest(files, TIME.onTestDevice())).requireSaved()
                assertTrue(database.histories(pages).all { it.copied.isEmpty() })

                val koinly =
                    database.reportQueries
                        .reportSources()
                        .awaitAsList()
                        .single { it.name == "koinly.csv" }
                        .source_id
                val theirs =
                    database.reportQueries
                        .reportRecords()
                        .awaitAsList()
                        .single { it.source_id == koinly }
                        .id
                val adopt = listOf(RequestDecision.Adopt(theirs))
                database.applyRequest(ImportRequest(time = TIME.onTestDevice(), decisions = adopt)).requireSaved()

                val counted = database.histories(pages).filter { it.copied.isNotEmpty() }
                assertEquals(listOf("You counted it"), counted.map { it.title })
                val copy = counted.single().copied.single()
                assertEquals("Copied from koinly.csv", copy.says)
                val place = pages.place(null, checkNotNull(copy.place.line))
                assertEquals(copy.source, place?.sourceId)
            }
        }
}

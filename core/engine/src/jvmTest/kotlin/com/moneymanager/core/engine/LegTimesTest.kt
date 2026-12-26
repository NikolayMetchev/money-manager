package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.integrityProblems
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.db.withInMemoryLedger
import com.moneymanager.core.model.AccountRecord
import com.moneymanager.core.model.AssetIdentifier
import com.moneymanager.core.model.AssetRecord
import com.moneymanager.core.model.EventTime
import com.moneymanager.core.model.Fact
import com.moneymanager.core.model.ImportBatch
import com.moneymanager.core.model.ImportLine
import com.moneymanager.core.model.ImportRecord
import com.moneymanager.core.model.LineAccount
import com.moneymanager.core.model.Place
import com.moneymanager.core.model.Reading
import com.moneymanager.core.model.SourceKey
import com.moneymanager.core.model.SourceRow
import com.moneymanager.core.model.Standing
import com.moneymanager.core.model.TransactionIdentifier
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

/** Each amount has the date and time that its account's statement gives. */
class LegTimesTest {
    private val row = SourceRow(0, 1)

    @Test
    fun `each account keeps the date of its own statement`() =
        times { database ->
            database.import(statement("Bank", payment("Bank", "Card", "-640", "2026-01-05")))
            database.import(statement("Card", payment("Card", "Bank", "640", "2026-01-02")))
            assertEquals("2026-01-02", database.date())
            assertEquals(mapOf("Bank" to "2026-01-05 null", "Card" to "2026-01-02 null"), database.legTimes())
        }

    @Test
    fun `a time comes from the record and a corrected one dates the amounts that the record knows`() =
        times { database ->
            val at = Instant.parse("2026-01-05T14:30:00Z")
            database.import(statement("Bank", payment("Bank", "Shop", "-10", "2026-01-05", at)))
            assertEquals(mapOf("Bank" to "2026-01-05 $at", "Shop" to "2026-01-05 $at"), database.legTimes())
            val record =
                database.ledgerQueries
                    .matchedRecords()
                    .awaitAsOne()
                    .record_id
            val later = Instant.parse("2026-01-06T09:00:00Z")
            val decision = database.correctDate(record, EventTime.Exact(later), TIME)
            assertEquals("2026-01-06", database.date())
            assertEquals(mapOf("Bank" to "2026-01-06 $later", "Shop" to "2026-01-06 $later"), database.legTimes())
            database.correctDate(record, EventTime.DateOnly(LocalDate(2026, 1, 7)), TIME)
            assertEquals(mapOf("Bank" to "2026-01-07 null", "Shop" to "2026-01-07 null"), database.legTimes())
            database.withdrawDecision(decision, TIME)
        }

    @Test
    fun `each side keeps the date that a person gave it though each record names both`() =
        times { database ->
            database.import(statement("Bank", payment("Bank", "Card", "-640", "2026-01-05")))
            database.import(statement("Card", payment("Card", "Bank", "640", "2026-01-02")))
            val [bank, card] =
                database.ledgerQueries
                    .matchedRecords()
                    .awaitAsList()
                    .map { it.record_id }
                    .sorted()
            database.correctDate(bank, EventTime.DateOnly(LocalDate(2026, 1, 6)), TIME)
            database.correctDate(card, EventTime.DateOnly(LocalDate(2026, 1, 3)), TIME)
            assertEquals("2026-01-03", database.date())
            assertEquals(mapOf("Bank" to "2026-01-06 null", "Card" to "2026-01-03 null"), database.legTimes())
        }

    private suspend fun MoneyManagerDatabase.date(): String =
        ledgerQueries
            .transaction(transaction())
            .awaitAsOne()
            .event_date

    private suspend fun MoneyManagerDatabase.transaction(): Long =
        ledgerQueries
            .matchedRecords()
            .awaitAsList()
            .map { it.transaction_id }
            .distinct()
            .single()

    private suspend fun MoneyManagerDatabase.import(file: FileBatch) =
        assertTrue(applyRequest(ImportRequest(listOf(file), TIME)).requireSaved().changed)

    /** The date and time of the amount on each account. */
    private suspend fun MoneyManagerDatabase.legTimes(): Map<String, String> =
        ledgerQueries
            .transactionLegs(transaction())
            .awaitAsList()
            .associate {
                val time = if (it.date_only == 1L) null else Instant.fromEpochMilliseconds(it.timestamp)
                it.account to "${it.event_date} $time"
            }

    private fun payment(
        own: String,
        other: String,
        amount: String,
        date: String,
        instant: Instant? = null,
    ): ImportRecord {
        val value = BigDecimal(amount)
        return ImportRecord(
            instant?.let { EventTime.Exact(it) } ?: EventTime.DateOnly(LocalDate.parse(date)),
            "Payment",
            lines = listOf(line(Standing.Own, own, value), line(Standing.Claimed, other, -value)),
            identifiers = setOf(TransactionIdentifier("Bank id", "payment-1")),
        )
    }

    private fun line(
        standing: Standing,
        name: String,
        value: BigDecimal,
    ) = ImportLine(
        standing,
        LineAccount.Reported(AccountRecord(listOf(Fact(name)), emptyList())),
        AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode("GBP")))),
        value,
        setOf(row),
        listOf(Place.Cell(0, 1, 0)),
    )

    private fun statement(
        name: String,
        record: ImportRecord,
    ) = FileBatch(
        "$name.csv",
        mapOf(row to listOf("row")),
        ImportBatch(SourceKey(name), producedAt = TIME.time, reading = Reading(name), records = listOf(record)),
        name.encodeToByteArray(),
    )

    private fun times(block: suspend (MoneyManagerDatabase) -> Unit) =
        runTest {
            withInMemoryLedger { database ->
                block(database)
                assertEquals(emptyList(), database.integrityProblems())
            }
        }
}

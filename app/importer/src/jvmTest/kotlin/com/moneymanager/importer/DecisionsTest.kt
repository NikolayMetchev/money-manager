package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.integrityProblems
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.AssetRecord
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.ImportBatch
import com.moneymanager.domain.model.ImportLine
import com.moneymanager.domain.model.ImportRecord
import com.moneymanager.domain.model.LineAccount
import com.moneymanager.domain.model.Outcome
import com.moneymanager.domain.model.Place
import com.moneymanager.domain.model.Reading
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.Standing
import com.moneymanager.domain.model.TransactionIdentifier
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.SourceChange
import com.moneymanager.observationmatcher.ChosenFact
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

class DecisionsTest {
    @Test
    fun `a correction changes both sides and one that would not add up is refused`() =
        decisions { database ->
            database.import(statement("Card", payment("Card", "Hotel", "-50.00")))
            val record = database.onlyRecord()
            val [card, hotel] = database.lines(record)
            database.correctAmounts(mapOf(card to BigDecimal("-47.30"), hotel to BigDecimal("47.30")), TIME)
            assertEquals(setOf("Card" to "-47.3", "Hotel" to "47.3"), database.legs())
            assertFailsWith<IllegalArgumentException> { database.correctAmounts(mapOf(card to BigDecimal("-40")), TIME) }
            assertEquals(setOf("Card" to "-47.3", "Hotel" to "47.3"), database.legs())
            assertEquals(
                1,
                database.read.decisionsQueries
                    .amountsInForce()
                    .awaitAsList()
                    .size / 2,
            )
        }

    @Test
    fun `a corrected scan matches the statement it disagreed with`() =
        decisions { database ->
            database.import(statement("Card scan", payment("Card", "Bank", "649.00")))
            database.import(statement("Bank", payment("Bank", "Card", "-640.00")))
            assertEquals(2, database.transactions().size)
            val scan = database.recordOf("Card scan")
            val [card, bank] = database.lines(scan)
            database.correctAmounts(mapOf(card to BigDecimal("640"), bank to BigDecimal("-640")), TIME)
            assertEquals(1, database.transactions().size)
            assertEquals(setOf("Card" to "640", "Bank" to "-640"), database.legs())
        }

    @Test
    fun `two files of one payment stay one payment when one is corrected`() =
        decisions { database ->
            database.import(statement("Card A", payment("Card", "Hotel", "-50.00")))
            database.import(statement("Card B", payment("Card", "Hotel", "-50.00")))
            assertEquals(1, database.transactions().size)
            val [card, hotel] = database.lines(database.recordOf("Card B"))
            database.correctAmounts(mapOf(card to BigDecimal("-47.30"), hotel to BigDecimal("47.30")), TIME)
            assertEquals(1, database.transactions().size)
            assertEquals(setOf("Card" to "-47.3", "Hotel" to "47.3"), database.legs())
        }

    @Test
    fun `an older record can be believed and newer evidence is flagged`() =
        decisions { database ->
            val id = setOf(TransactionIdentifier("Bank id", "hold-1"))
            database.import(statement("Card hold", payment("Card", "Hotel", "-50.00", identifiers = id), produced = MAY_3))
            database.import(statement("Card settled", payment("Card", "Hotel", "-47.30", identifiers = id), produced = MAY_8))
            assertEquals(setOf("Card" to "-47.3", "Hotel" to "47.3"), database.legs())
            database.believe(database.recordOf("Card hold"), ChosenFact.AMOUNT, TIME)
            assertEquals(setOf("Card" to "-50", "Hotel" to "50"), database.legs())
            val transaction = database.transactions().single()
            assertTrue(database.newerEvidence(transaction).isEmpty())
            database.import(statement("Card later", payment("Card", "Hotel", "-47.30", identifiers = id), produced = MAY_9))
            assertEquals(setOf("Card" to "-50", "Hotel" to "50"), database.legs())
            assertTrue(NewerEvidence(ChosenFact.AMOUNT, "-47.3") in database.newerEvidence(transaction))
        }

    @Test
    fun `a declined record is void until a newer record says it happened unless a person believes it`() =
        decisions { database ->
            val id = setOf(TransactionIdentifier("Bank id", "card-1"))
            val declined = payment("Card", "Hotel", "-50.00", identifiers = id, outcome = Outcome.Declined("Declined by the bank"))
            database.import(statement("Card hold", declined, produced = MAY_3))
            val transaction = database.transactions().single()
            assertEquals(
                "Declined by the bank",
                database.read.ledgerQueries
                    .transaction(transaction)
                    .awaitAsOne()
                    .void_reason,
            )
            database.import(statement("Card settled", payment("Card", "Hotel", "-50.00", identifiers = id), produced = MAY_8))
            assertEquals(
                null,
                database.read.ledgerQueries
                    .transaction(transaction)
                    .awaitAsOne()
                    .void_reason,
            )
            database.believe(database.recordOf("Card hold"), ChosenFact.VOID, TIME)
            assertEquals(
                "Declined by the bank",
                database.read.ledgerQueries
                    .transaction(transaction)
                    .awaitAsOne()
                    .void_reason,
            )
        }

    @Test
    fun `a date and description can be corrected and withdrawn`() =
        decisions { database ->
            database.import(statement("Card", payment("Card", "Hotel", "-50.00")))
            val record = database.onlyRecord()
            val transaction = database.transactions().single()
            val date = database.correctDate(record, EventTime.DateOnly(LocalDate(2026, 11, 30)), TIME)
            database.correctDescription(record, "Hotel stay", TIME)
            val corrected =
                database.read.ledgerQueries
                    .transaction(transaction)
                    .awaitAsOne()
            assertEquals("2026-11-30" to "Hotel stay", corrected.event_date to corrected.description)
            database.withdrawDecision(date, TIME)
            assertEquals(
                "2026-12-01",
                database.read.ledgerQueries
                    .transaction(transaction)
                    .awaitAsOne()
                    .event_date,
            )
            assertFailsWith<IllegalArgumentException> { database.withdrawDecision(date, TIME) }
        }

    @Test
    fun `joining keeps the older id and taking apart keeps the oldest record id`() =
        decisions { database ->
            database.import(statement("Card", payment("Card", "Hotel", "-50.00")))
            database.import(statement("Hotel", payment("Hotel", "Card", "50.00", date = LocalDate(2026, 12, 20))))
            val [older, newer] = database.transactions()
            val card = database.recordOf("Card")
            val hotel = database.recordOf("Hotel")
            val join = database.decideSameEvent(card, hotel, true, TIME)
            assertEquals(listOf(older), database.transactions())
            assertEquals(
                older,
                database.read.ledgerQueries
                    .recordTransaction(hotel)
                    .awaitAsOne(),
            )
            database.withdrawDecision(join, TIME)
            assertEquals(2, database.transactions().size)
            assertEquals(
                older,
                database.read.ledgerQueries
                    .recordTransaction(card)
                    .awaitAsOne(),
            )
            assertNotEquals(
                newer,
                database.read.ledgerQueries
                    .recordTransaction(hotel)
                    .awaitAsOne(),
            )

            database.import(statement("Card copy", payment("Card", "Hotel", "-50.00")))
            assertEquals(
                older,
                database.read.ledgerQueries
                    .recordTransaction(database.recordOf("Card copy"))
                    .awaitAsOne(),
            )
            database.decideSameEvent(database.recordOf("Card copy"), card, false, TIME)
            assertEquals(
                older,
                database.read.ledgerQueries
                    .recordTransaction(card)
                    .awaitAsOne(),
            )
            assertNotEquals(
                older,
                database.read.ledgerQueries
                    .recordTransaction(database.recordOf("Card copy"))
                    .awaitAsOne(),
            )
        }

    @Test
    fun `a removed source hands its decision to the record that remains or keeps it`() =
        decisions { database ->
            database.import(statement("Card A", payment("Card", "Hotel", "-50.00")))
            database.import(statement("Card B", payment("Card", "Hotel", "-50.00")))
            val [card, hotel] = database.lines(database.recordOf("Card A"))
            val [decision] = database.correctAmounts(mapOf(card to BigDecimal("-47.30"), hotel to BigDecimal("47.30")), TIME)
            assertTrue(database.changeFileSource(SourceKey("Card A"), SourceChange.REMOVE, TIME))
            assertEquals(setOf("Card" to "-47.3", "Hotel" to "47.3"), database.legs())
            val remaining = database.lines(database.recordOf("Card B")).toSet()
            val moved =
                database.read.decisionsQueries
                    .amountsInForce()
                    .awaitAsList()
                    .map { it.record_line_id }
            assertTrue(moved.containsAll(remaining))
            assertTrue(
                database.read.decisionsQueries
                    .decisionInForce(decision)
                    .awaitAsOne(),
            )

            val voided = database.voidRecord(database.recordOf("Card B"), "Declined", TIME)
            assertTrue(database.changeFileSource(SourceKey("Card B"), SourceChange.REMOVE, TIME))
            assertTrue(database.transactions().isEmpty())
            assertTrue(
                database.read.decisionsQueries
                    .decisionInForce(voided)
                    .awaitAsOne(),
            )
            assertTrue(database.changeFileSource(SourceKey("Card B"), SourceChange.RESTORE, TIME))
            assertEquals(
                "Declined",
                database.read.ledgerQueries
                    .transaction(database.transactions().single())
                    .awaitAsOne()
                    .void_reason,
            )
        }

    @Test
    fun `a fee inserted before a corrected payment never takes its decision`() =
        decisions { database ->
            val paid = payment("Card", "Hotel", "-50.00")
            database.import(statement("Card", paid))
            val [card, hotel] = database.lines(database.onlyRecord())
            val corrections = database.correctAmounts(mapOf(card to BigDecimal("-47.30"), hotel to BigDecimal("47.30")), TIME)
            val fee = payment("Card", "Card Fees", "-2.00")
            database.import(statement("Card", fee, paid.atRow(2)))
            // The reading moved every row, so nothing says which line the correction was about: it waits for review.
            assertEquals(setOf("Card" to "-50", "Hotel" to "50", "Card" to "-2", "Card Fees" to "2"), database.legs())
            val waiting =
                database.read.decisionsQueries
                    .decisionsForReview()
                    .awaitAsList()
            assertEquals(corrections.toSet(), waiting.map { it.decision_id }.toSet())
            assertTrue(waiting.all { Regex("""originalAmount":"-?50"""").containsMatchIn(it.content) })
        }

    @Test
    fun `a decision whose record cannot be told apart waits for review`() =
        decisions { database ->
            val paid = payment("Card", "Hotel", "-50.00")
            database.import(statement("Card", paid))
            val [card, hotel] = database.lines(database.onlyRecord())
            val corrections = database.correctAmounts(mapOf(card to BigDecimal("-47.30"), hotel to BigDecimal("47.30")), TIME)
            database.import(statement("Card", paid.atRow(2), paid.atRow(3)))
            val waiting =
                database.read.decisionsQueries
                    .decisionsForReview()
                    .awaitAsList()
                    .map { it.decision_id }
            assertEquals(corrections.toSet(), waiting.toSet())
            assertEquals(setOf("Card" to "-50", "Hotel" to "50"), database.legs())
        }

    private fun decisions(test: suspend (LedgerDatabase) -> Unit) =
        runTest {
            withInMemoryLedger { database ->
                test(database)
                assertTrue(database.integrityProblems().isEmpty())
            }
        }

    private suspend fun LedgerDatabase.import(file: FileBatch) = assertTrue(applyRequest(ImportRequest(listOf(file), TIME)).changed)

    private suspend fun LedgerDatabase.onlyRecord(): Long =
        this.read.ledgerQueries
            .matchedRecords()
            .awaitAsOne()
            .record_id

    private suspend fun LedgerDatabase.recordOf(source: String): Long {
        val file =
            this.read.filesQueries
                .fileByChecksum(source)
                .awaitAsOne()
        return read.ledgerQueries
            .matchedRecords()
            .awaitAsList()
            .map { it.record_id }
            .single {
                this.read.decisionsQueries
                    .recordSource(it)
                    .awaitAsOne() == file
            }
    }

    private suspend fun LedgerDatabase.lines(record: Long): List<Long> =
        this.read.ledgerQueries
            .recordLines(record)
            .awaitAsList()
            .map { it.id }

    private suspend fun LedgerDatabase.transactions(): List<Long> =
        this.read.ledgerQueries
            .matchedRecords()
            .awaitAsList()
            .map { it.transaction_id }
            .distinct()
            .sorted()

    private suspend fun LedgerDatabase.legs(): Set<Pair<String, String>> =
        this.testReads.ledgerReadsQueries
            .allLegs()
            .awaitAsList()
            .map { it.account to BigDecimal(it.amount).toString() }
            .toSet()

    private fun statement(
        source: String,
        vararg records: ImportRecord,
        produced: Instant = TIME.time,
    ): FileBatch {
        val rows = records.flatMap { it.lines.flatMap { line -> line.rows } }.distinct().associateWith { listOf("row") }
        return FileBatch(
            "$source.csv",
            rows,
            ImportBatch(SourceKey(source), producedAt = produced, reading = Reading(source), records = records.toList()),
            source.encodeToByteArray(),
        )
    }

    private fun payment(
        account: String,
        counterparty: String,
        amountText: String,
        date: LocalDate = LocalDate(2026, 12, 1),
        row: Int = 1,
        identifiers: Set<TransactionIdentifier> = emptySet(),
        outcome: Outcome = Outcome.Happened,
    ): ImportRecord {
        val amount = BigDecimal(amountText)
        return ImportRecord(
            EventTime.DateOnly(date),
            "Payment",
            lines = listOf(line(Standing.Own, account, amount, row), line(Standing.Claimed, counterparty, -amount, row)),
            identifiers = identifiers,
            outcome = outcome,
        )
    }

    private fun ImportRecord.atRow(row: Int): ImportRecord =
        copy(lines = lines.map { it.copy(rows = setOf(SourceRow(0, row)), places = listOf(Place.Cell(0, row, 0))) })

    private fun line(
        standing: Standing,
        name: String,
        value: BigDecimal,
        row: Int,
    ): ImportLine =
        ImportLine(
            standing,
            LineAccount.Reported(AccountRecord(listOf(Fact(name)), emptyList())),
            AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode("GBP")))),
            value,
            setOf(SourceRow(0, row)),
            listOf(Place.Cell(0, row, 0)),
        )

    private companion object {
        val MAY_3: Instant = Instant.parse("2026-05-03T00:00:00Z")
        val MAY_8: Instant = Instant.parse("2026-05-08T00:00:00Z")
        val MAY_9: Instant = Instant.parse("2026-05-09T00:00:00Z")
    }
}

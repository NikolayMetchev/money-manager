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
import com.moneymanager.domain.model.Place
import com.moneymanager.domain.model.Reading
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.Standing
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.observationmatcher.Line
import com.moneymanager.observationmatcher.Movement
import com.moneymanager.observationmatcher.Record
import com.moneymanager.observationmatcher.match
import com.moneymanager.observationmatcher.matchAll
import com.moneymanager.observationmatcher.toLedgerUnits
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.time.Duration.Companion.minutes

/**
 * The engine's promises (import-engine/README.md, "What it promises"), over made-up histories whose right answer is known:
 * every event is one transaction, whichever statements record it and in whatever order they arrive.
 */
class PromisesTest {
    @Test
    fun `thousands of made-up histories are worked out right in any order`() {
        for (seed in 0 until 3_000) {
            val history = History.generate(Random(seed))
            val records = history.statements.flatMap { [source, events] -> events.map { history.record(source, it) } }
            val random = Random(seed)
            repeat(SHUFFLES) {
                val worked = checkTransactions(match(records.shuffled(random)).map(::conclude))
                assertEquals(emptyList(), worked.mapNotNull { conclusion -> conclusion.setAside }, "seed $seed")
                assertEquals(
                    history.expected(),
                    worked.map { conclusion -> shape(conclusion.date, conclusion.movements) }.sorted(),
                    "seed $seed",
                )
            }
        }
    }

    @Test
    fun `files in every order give the right transactions and keep every promise`() =
        runTest(timeout = 10.minutes) {
            for (seed in 0 until 60) {
                val history = History.generate(Random(seed))
                val files = history.statements.map { [source, events] -> history.file(source, events) }
                val voided = history.events.first()
                val outcomes =
                    orders(files, Random(seed)).map { order ->
                        withInMemoryLedger { database ->
                            database.importOneByOne(order, history, voided)
                            database.checkTwiceAndAllOrNothing(order, seed)
                            assertEquals(emptyList(), database.integrityProblems(), "seed $seed")
                            database.transactionShapes().sorted()
                        }
                    }
                val expected = history.expected(voided)
                for (outcome in outcomes) assertEquals(expected, outcome, "seed $seed")
            }
        }

    @Test
    fun `an account's history replayed month by month always shows the right balance`() =
        runTest(timeout = 10.minutes) {
            for (seed in 0 until 40) {
                val history = History.generate(Random(seed), days = 90)
                val [replayed, others] = history.statements.entries.partition { it.key == CURRENT }
                val months =
                    replayed
                        .single()
                        .value
                        .groupBy { (it.day - 1) / 30 }
                        .toSortedMap()
                withInMemoryLedger { database ->
                    for ([source, events] in others) {
                        database
                            .applyRequest(ImportRequest(listOf(history.file(source, events)), TIME))
                            .requireSaved()
                    }
                    val imported = mutableSetOf<Event>()
                    val elsewhere = others.flatMap { it.value }.toSet()
                    for ([month, events] in months) {
                        imported += events
                        val file = history.file("$CURRENT month ${month + 1}", events, own = CURRENT)
                        database.applyRequest(ImportRequest(listOf(file), TIME)).requireSaved()
                        // What the account holds is everything its statements so far list, and what the other statements say about it.
                        assertEquals(
                            history.balance(CURRENT) { it in imported || it in elsewhere },
                            database.currentBalance().toLedgerUnits(),
                            "seed $seed",
                        )
                    }
                    assertEquals(history.expected(), database.transactionShapes().sorted(), "seed $seed")
                    assertEquals(emptyList(), database.integrityProblems(), "seed $seed")
                }
            }
        }

    /** Imports the files one request each, checking promises 1, 4, 5 and 7 after every one. */
    private suspend fun LedgerDatabase.importOneByOne(
        order: List<FileBatch>,
        history: History,
        voided: Event,
    ) {
        var decided = false
        for (file in order) {
            val others = recordsBySource().filterKeys { it != file.batch.source.value }
            val before = checkNotNull(baseline())
            val report = applyRequest(ImportRequest(listOf(file), TIME)).requireSaved()
            // 1. The batch is the truth about its source.
            assertEquals(file.batch.records.size, recordsBySource()[file.batch.source.value]?.size)
            // 4. Other sources are never altered.
            assertEquals(others, recordsBySource().filterKeys { it != file.batch.source.value })
            // 7. Nothing is silent: every record counts, or the report says why not.
            assertEquals(emptyList(), report.setAside)
            assertReachIsWhole(before, recordsForMatching(), seed = file.batch.source.value)
            // What the import kept, and reports, is what working everything out again gives.
            val again = suggestionsOf(workOut())
            assertEquals(again, suggestions())
            assertEquals(
                again.matches.toSet() to again.accounts.toSet(),
                (report.matchSuggestions + report.waiting.matchSuggestions).toSet() to
                    (report.accountSuggestions + report.waiting.accountSuggestions).toSet(),
            )
            if (!decided && file.batch.records.any { it.description == voided.description }) {
                val record =
                    read.reportQueries
                        .reportRecords()
                        .awaitAsList()
                        .first { it.description == voided.description }
                        .id
                val undecided = checkNotNull(baseline())
                applyRequest(ImportRequest(time = TIME, decisions = listOf(RequestDecision.Void(record, VOID)))).requireSaved()
                assertReachIsWhole(undecided, recordsForMatching(), seed = VOID)
                decided = true
            }
        }
        // 5. People are never overruled.
        assertEquals(history.events.count { it.description == voided.description }, voidedCount())
    }

    /** Matching what a change reached, from what was stored before it, gives what matching everything does. */
    private fun assertReachIsWhole(
        before: Baseline,
        records: List<Record>,
        seed: String,
    ) {
        assertSame(matchAll(records), checkNotNull(matchReached(before, records, Int.MAX_VALUE)), seed)
    }

    /** 2. Doing it twice changes nothing. 6. All or nothing. */
    private suspend fun LedgerDatabase.checkTwiceAndAllOrNothing(
        files: List<FileBatch>,
        seed: Int,
    ) {
        val mark = read.ledgerQueries.mark().awaitAsOne()
        val again = applyRequest(ImportRequest(files, TIME)).requireSaved()
        assertFalse(again.changed, "seed $seed")
        assertEquals(mark, read.ledgerQueries.mark().awaitAsOne(), "seed $seed")
        val broken =
            FileBatch(
                "broken.csv",
                mapOf(SourceRow(0, 1) to listOf("broken")),
                ImportBatch(SourceKey("broken"), producedAt = TIME.time, reading = Reading("broken"), records = listOf(oneLine())),
                "broken".encodeToByteArray(),
            )
        val goodEvent = Event(1, 1, CURRENT, SHOP, 100, "Good")
        val good = History(listOf(goodEvent), emptyMap()).file("Good", listOf(goodEvent))
        assertEquals(RequestStatus.REFUSED, applyRequest(ImportRequest(listOf(good, broken), TIME)).status, "seed $seed")
        assertEquals(mark, read.ledgerQueries.mark().awaitAsOne(), "seed $seed")
    }

    private suspend fun LedgerDatabase.recordsBySource(): Map<String, List<String>> {
        val sources =
            read.reportQueries
                .reportSources()
                .awaitAsList()
                .associate { it.source_id to it.checksum }
        val lines =
            read.reportQueries
                .reportRecordLines()
                .awaitAsList()
                .groupBy { it.record_id }
        return read.reportQueries.reportRecords().awaitAsList().groupBy({ sources.getValue(it.source_id) }) { record ->
            "${record.event_date} ${record.description} " +
                lines[record.id].orEmpty().joinToString { "${it.standing} ${it.account} ${it.amount}" }
        }
    }

    private suspend fun LedgerDatabase.transactionIds(): List<Long> =
        read.ledgerQueries
            .matchedRecords()
            .awaitAsList()
            .map { it.transaction_id }
            .distinct()

    private suspend fun LedgerDatabase.transactionShapes(): List<String> =
        transactionIds().map { transaction ->
            val stored = read.ledgerQueries.transaction(transaction).awaitAsOne()
            val legs = read.ledgerQueries.transactionLegsWithAccounts(transaction).awaitAsList()
            shape(stored.event_date, legs.map { Movement(it.account, it.asset, BigDecimal(it.amount)) }) +
                (if (stored.void_reason != null) " void" else "")
        }

    private suspend fun LedgerDatabase.voidedCount(): Int =
        transactionIds().count {
            read.ledgerQueries
                .transaction(it)
                .awaitAsOne()
                .void_reason != null
        }

    private suspend fun LedgerDatabase.currentBalance(): BigDecimal =
        testReads.ledgerReadsQueries
            .allLegs()
            .awaitAsList()
            .filter { it.account == CURRENT }
            .fold(BigDecimal.ZERO) { sum, leg -> sum + BigDecimal(leg.amount) }

    private fun oneLine() =
        ImportRecord(
            EventTime.DateOnly(LocalDate(2026, 1, 1)),
            "Half a transfer",
            lines = listOf(importLine(Standing.Claimed, SHOP, BigDecimal("1"), 1)),
        )

    /** At most six orders of the files: all of them when there are few. */
    private fun orders(
        files: List<FileBatch>,
        random: Random,
    ): List<List<FileBatch>> {
        val all = permutations(files)
        return if (all.size <= MAX_ORDERS) all else all.shuffled(random).take(MAX_ORDERS)
    }

    private fun <T> permutations(items: List<T>): List<List<T>> =
        if (items.size <= 1) {
            listOf(items)
        } else {
            items.flatMap { first -> permutations(items - first).map { listOf(first) + it } }
        }

    /** One event of a made-up history: [amount] pence from [from] to [to]. */
    private data class Event(
        val id: Int,
        val day: Int,
        val from: String,
        val to: String,
        val amount: Int,
        val description: String = "Event $id",
    ) {
        val date: String get() = LocalDate(2026, 1, 1).plus(day - 1, DateTimeUnit.DAY).toString()
        val value: BigDecimal get() = BigDecimal(amount).movePointLeft(2)
    }

    private class History(
        val events: List<Event>,
        /** Each statement, by the own account it is of, and the events it lists. */
        val statements: Map<String, List<Event>>,
    ) {
        fun expected(voided: Event? = null): List<String> =
            events
                .map { event ->
                    shape(
                        event.date,
                        listOf(Movement(event.from, "GBP", BigDecimal.ZERO - event.value), Movement(event.to, "GBP", event.value)),
                    ) +
                        (if (event == voided) " void" else "")
                }.sorted()

        fun balance(
            account: String,
            known: (Event) -> Boolean,
        ): String =
            events
                .filter(known)
                .fold(BigDecimal.ZERO) { sum, event ->
                    when (account) {
                        event.from -> sum - event.value
                        event.to -> sum + event.value
                        else -> sum
                    }
                }.toLedgerUnits()

        fun record(
            source: String,
            event: Event,
        ): Record {
            val [own, claim] = sides(source, event)
            return Record(
                SourceKey(source),
                event.date,
                event.description,
                listOf(
                    Line(Standing.Own, Movement(own.first, "GBP", own.second)),
                    Line(Standing.Claimed, Movement(claim.first, "GBP", claim.second)),
                ),
            )
        }

        fun file(
            source: String,
            events: List<Event>,
            own: String = source,
        ): FileBatch {
            val records =
                events.mapIndexed { index, event ->
                    val [mine, theirs] = sides(own, event)
                    ImportRecord(
                        EventTime.DateOnly(LocalDate.parse(event.date)),
                        event.description,
                        lines =
                            listOf(
                                importLine(Standing.Own, mine.first, mine.second, index + 1),
                                importLine(Standing.Claimed, theirs.first, theirs.second, index + 1),
                            ),
                    )
                }
            return FileBatch(
                "$source.csv",
                records.indices.associate { SourceRow(0, it + 1) to listOf(source, events[it].description) },
                ImportBatch(SourceKey(source), producedAt = TIME.time, reading = Reading(source), records = records),
                (source + events.joinToString { it.description }).encodeToByteArray(),
            )
        }

        private fun sides(
            own: String,
            event: Event,
        ): Pair<Pair<String, BigDecimal>, Pair<String, BigDecimal>> {
            val out = event.from to BigDecimal.ZERO - event.value
            val into = event.to to event.value
            return if (own == event.from) out to into else into to out
        }

        companion object {
            /**
             * Events between our accounts and with outsiders. A statement lists every event of its account, and some accounts have
             * none, so their events are known only from the other side. Amounts
             * repeat on purpose, as two equal payments on one day are the hard case.
             */
            fun generate(
                random: Random,
                days: Int = 10,
            ): History {
                val events =
                    (0 until random.nextInt(3, 10)).map { id ->
                        val [payer, payee] =
                            if (random.nextInt(100) < INTERNAL_PERCENT) {
                                OWN.shuffled(random).take(2)
                            } else {
                                listOf(OWN.random(random), OUTSIDERS.random(random)).shuffled(random)
                            }
                        Event(id, random.nextInt(1, days + 1), payer, payee, listOf(100, 2_500, random.nextInt(1, 100_000)).random(random))
                    }
                val withStatements = OWN.filterIndexed { index, _ -> index == 0 || random.nextInt(100) >= NO_STATEMENT_PERCENT }
                val statements =
                    withStatements
                        .associateWith { account -> events.filter { event -> event.from == account || event.to == account } }
                        .filterValues { it.isNotEmpty() }
                val recorded = statements.values.flatten().toSet()
                return History(events.filter { it in recorded }, statements)
            }
        }
    }

    private companion object {
        const val CURRENT = "Current"
        const val SHOP = "Shop"
        const val VOID = "Never happened"
        const val MAX_ORDERS = 6
        const val SHUFFLES = 3
        const val NO_STATEMENT_PERCENT = 25
        const val INTERNAL_PERCENT = 60
        val OWN = listOf(CURRENT, "Savings", "Card")
        val OUTSIDERS = listOf(SHOP, "Employer")
        val GBP = AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode("GBP"))))

        fun shape(
            date: String,
            movements: List<Movement>,
        ): String = "$date " + movements.map { "${it.account} ${it.amount.toLedgerUnits()}" }.sorted().joinToString(" ", postfix = " ")

        fun importLine(
            standing: Standing,
            account: String,
            amount: BigDecimal,
            row: Int,
        ) = ImportLine(
            standing,
            LineAccount.Reported(AccountRecord(listOf(Fact(account)), emptyList())),
            GBP,
            amount,
            setOf(SourceRow(0, row)),
            listOf(Place.Cell(0, row, 0)),
        )
    }
}

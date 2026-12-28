package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.integrityProblems
import com.moneymanager.database.saveHolidayCalendar
import com.moneymanager.database.setLedgerDefaultLocation
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.AssetRecord
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.Gap
import com.moneymanager.domain.model.GapKind
import com.moneymanager.domain.model.ImportBatch
import com.moneymanager.domain.model.ImportLine
import com.moneymanager.domain.model.ImportRecord
import com.moneymanager.domain.model.LineAccount
import com.moneymanager.domain.model.Place
import com.moneymanager.domain.model.Reading
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.Standing
import com.moneymanager.importengineapi.AnswerAccount
import com.moneymanager.importengineapi.AnswerLine
import com.moneymanager.importengineapi.Edit
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.SameAccountReason
import com.moneymanager.importengineapi.Setting
import com.moneymanager.importengineapi.SourceChange
import com.moneymanager.observationmatcher.SuggestionKind
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** What is kept of "Are these one?" is always what matching everything again would ask. */
class SuggestionsTest {
    @Test
    fun `after any change the kept suggestions are the ones worked out again`() =
        runTest(timeout = 20.minutes) {
            val asked = mutableSetOf<Enum<*>>()
            val done = mutableMapOf<String, Int>()
            for (seed in 0 until HISTORIES) {
                val random = Random(seed)
                withInMemoryLedger { database ->
                    // Every statement first, in any order: there is little to change before.
                    val actions = SOURCES.shuffled(random).map { "import $it" } + List(CHANGES) { ACTIONS.random(random) }
                    for ([step, action] in actions.withIndex()) {
                        val before =
                            database.read.ledgerQueries
                                .mark()
                                .awaitAsOne()
                        database.act(action, random)
                        if (database.read.ledgerQueries
                                .mark()
                                .awaitAsOne() != before
                        ) {
                            done.merge(action.substringBefore(' '), 1, Int::plus)
                        }
                        val kept = database.suggestions()
                        assertEquals(database.suggestionsOf(database.workOut()), kept, "seed $seed, step $step: $action")
                        asked += kept.matches.map { it.kind } + kept.accounts.map { it.reason }
                        assertEquals(emptyList(), database.integrityProblems(), "seed $seed, step $step: $action")
                    }
                    assertEquals(emptyList(), database.integrityProblems(), "seed $seed")
                }
            }
            // The histories are only worth something if they ask every kind of question, and change it in every way.
            assertEquals((SuggestionKind.entries + SameAccountReason.entries).toSet(), asked)
            assertEquals((ACTIONS + "import").toSet(), done.keys)
        }

    @Test
    fun `an unchanged question stays the same one`() =
        runTest {
            withInMemoryLedger { database ->
                database.applyRequest(ImportRequest(vague(), TIME)).requireSaved()
                val first =
                    database.read.suggestionsQueries
                        .suggestions()
                        .awaitAsList()
                assertTrue(first.isNotEmpty())
                database
                    .applyRequest(ImportRequest(listOf(statement("Other", listOf(record("Other", "Shop", "-3", 20)))), TIME))
                    .requireSaved()
                assertEquals(
                    first,
                    database.read.suggestionsQueries
                        .suggestions()
                        .awaitAsList(),
                )
            }
        }

    @Test
    fun `a question that was there before is not one that a request causes`() =
        runTest {
            withInMemoryLedger { database ->
                val first = database.applyRequest(ImportRequest(vague(), TIME)).requireSaved()

                val report =
                    database
                        .applyRequest(ImportRequest(listOf(statement("Other", listOf(record("Other", "Shop", "-3", 20)))), TIME))
                        .requireSaved()

                assertEquals(emptyList(), report.matchSuggestions)
                assertEquals(first.matchSuggestions, report.waiting.matchSuggestions)
            }
        }

    @Test
    fun `a preview keeps nothing`() =
        runTest {
            withInMemoryLedger { database ->
                val preview = database.previewRequest(ImportRequest(vague(), TIME))
                assertTrue(preview.report.matchSuggestions.isNotEmpty())
                assertEquals(Suggestions(emptyList(), emptyList()), database.suggestions())
                assertEquals(preview.report.matchSuggestions, preview.confirm().matchSuggestions)
                assertEquals(preview.report.matchSuggestions, database.suggestions().matches)
            }
        }

    @Test
    fun `a location that changes is counted with before anything is matched again`() =
        runTest {
            withInMemoryLedger { database ->
                val files =
                    listOf(
                        statement("Current", listOf(record("Current", null, "-100", 5))),
                        statement("Savings", listOf(record("Savings", null, "100", 9))),
                        statement("Card", listOf(record("Card", null, "100", 9))),
                    )
                database.applyRequest(ImportRequest(files, TIME)).requireSaved()
                val apart = database.suggestions()
                assertTrue(apart.matches.isEmpty())
                database.location(setOf(DAYS_FROM.plus(9, DateTimeUnit.DAY)))
                assertNotEquals(apart, database.suggestions())
                assertEquals(database.suggestionsOf(database.workOut()), database.suggestions())
                database.createEntity(EntityKind.ACCOUNT, "Holiday fund", TIME)
                assertEquals(
                    false,
                    database.read.suggestionsQueries
                        .suggestionsAreOutdated()
                        .awaitAsOne(),
                )
                assertEquals(database.suggestionsOf(database.workOut()), database.suggestions())
            }
        }

    /** One of ours sent 100, and two others received it: which one is a question. */
    private fun vague() =
        listOf(
            statement("Current", listOf(record("Current", null, "-100", 5))),
            statement("Savings", listOf(record("Savings", null, "100", 5))),
            statement("Card", listOf(record("Card", null, "100", 5))),
        )

    private suspend fun LedgerDatabase.location(holidays: Set<LocalDate>) =
        setLedgerDefaultLocation(saveHolidayCalendar("Home", TimeZone.UTC, holidays))

    private suspend fun LedgerDatabase.act(
        action: String,
        random: Random,
    ) {
        val accounts = entities(EntityKind.ACCOUNT).map { it.id }
        when (action) {
            "read-again" -> {
                import(SOURCES.random(random), random)
            }

            "preview" -> {
                previewRequest(ImportRequest(listOf(made(SOURCES.random(random), random)), TIME))
                // Something for the count of what was done: a preview itself changes nothing.
                request(edits = listOf(Edit.Create(EntityKind.ACCOUNT, "Account ${random.nextInt()}")))
            }

            "remove", "restore", "erase" -> {
                request(sourceChanges = mapOf(SourceKey(SOURCES.random(random)) to SourceChange.valueOf(action.uppercase())))
            }

            "merge" -> {
                val [first, second] = accounts.shuffled(random).take(2)
                request(edits = listOf(Edit.Merge(first, second)))
            }

            "account-answer" -> {
                val suggestion = suggestions().accounts.randomOrNull(random) ?: return
                val merge = random.nextBoolean()
                val [first, second] = suggestion.first to suggestion.second
                request(edits = listOf(if (merge) Edit.Merge(first, second) else Edit.NotSame(first, second)))
            }

            "rename" -> {
                request(edits = listOf(Edit.Rename(accounts.random(random), "${ACCOUNTS.random(random)} ${random.nextInt(9)}")))
            }

            "delete-account" -> {
                request(edits = listOf(Edit.Delete(accounts.random(random))))
            }

            in DECISIONS -> {
                request(decisions = decisions(action, random))
            }

            "location" -> {
                if (random.nextBoolean()) {
                    location(List(3) { DAYS_FROM.plus(random.nextInt(DAYS), DateTimeUnit.DAY) }.toSet())
                } else {
                    val calendar = saveHolidayCalendar("Away", TimeZone.UTC, setOf(DAYS_FROM.plus(random.nextInt(DAYS), DateTimeUnit.DAY)))
                    changeSetting(accounts.random(random), Setting.Location(calendar), TIME)
                }
            }

            else -> {
                import(action.removePrefix("import "), random)
            }
        }
    }

    private suspend fun LedgerDatabase.decisions(
        action: String,
        random: Random,
    ): List<RequestDecision> {
        val records =
            read.ledgerQueries
                .matchedRecords()
                .awaitAsList()
                .map { it.record_id }
                .ifEmpty { return emptyList() }
        val record = records.random(random)
        return when (action) {
            "match-answer" -> {
                val suggestion = suggestions().matches.randomOrNull(random) ?: return emptyList()
                val same = random.nextBoolean()
                suggestion.records.drop(1).map { RequestDecision.SameEvent(suggestion.records.first(), it, same) }
            }

            "same-event" -> {
                val other = records.random(random)
                if (other == record) emptyList() else listOf(RequestDecision.SameEvent(record, other, random.nextBoolean()))
            }

            "void" -> {
                listOf(RequestDecision.Void(record, "It never happened"))
            }

            "amount" -> {
                val amount = BigDecimal(AMOUNTS.random(random))
                val lines = read.ledgerQueries.recordLines(record).awaitAsList()
                listOf(RequestDecision.CorrectAmounts(lines.associate { it.id to if (it.amount.startsWith("-")) -amount else amount }))
            }

            "date" -> {
                listOf(RequestDecision.CorrectDate(record, EventTime.DateOnly(DAYS_FROM.plus(random.nextInt(DAYS), DateTimeUnit.DAY))))
            }

            "gap" -> {
                val gap = openGaps().randomOrNull(random) ?: return emptyList()
                val account = entities(EntityKind.ACCOUNT).random(random).id
                val asset = entities(EntityKind.ASSET).random(random).id
                val line = AnswerLine(AnswerAccount.Known(account), asset, BigDecimal(AMOUNTS.random(random)))
                listOf(RequestDecision.AnswerGap(gap.record, gap.name, listOf(line)))
            }

            else -> {
                listOfNotNull(
                    testReads.decisionReadsQueries
                        .activeDecisions()
                        .awaitAsList()
                        .randomOrNull(random),
                ).map(RequestDecision::Withdraw)
            }
        }
    }

    private suspend fun LedgerDatabase.import(
        source: String,
        random: Random,
    ) = applyRequest(ImportRequest(listOf(made(source, random)), TIME)).requireSaved()

    /** Something that isn't allowed is refused, and then nothing may have changed. */
    private suspend fun LedgerDatabase.request(
        edits: List<Edit> = emptyList(),
        decisions: List<RequestDecision> = emptyList(),
        sourceChanges: Map<SourceKey, SourceChange> = emptyMap(),
    ) = applyRequest(ImportRequest(time = TIME, edits = edits, decisions = decisions, sourceChanges = sourceChanges))

    /**
     * A reading of a source that is mostly vague: few amounts and days, and other sides that are missing, misspelt or named.
     * Every reading of one source is of the same file, so another one replaces it.
     */
    private fun made(
        source: String,
        random: Random,
    ): FileBatch {
        val own = source.substringBefore(' ')
        val exchanges = own == EXCHANGE
        val records =
            List(random.nextInt(2, 6)) {
                val day = random.nextInt(DAYS)
                if (exchanges) {
                    val gives = source.endsWith("GBP")
                    val amount = if (gives) "-${AMOUNTS.random(random)}" else AMOUNTS.random(random)
                    record(own, null, amount, day % 2, if (gives) GBP else EUR, exchangedAt = random.nextInt(4))
                } else {
                    val amount = (if (random.nextBoolean()) "-" else "") + AMOUNTS.random(random)
                    val other = (ACCOUNTS + listOf(null, null, null)).filter { name -> name != own }.random(random)
                    record(own, other, amount, day, if (random.nextInt(6) == 0) EUR else GBP, gap = random.nextInt(5) == 0)
                }
            }
        return statement(source, records, if (exchanges) "Revolut" else null)
    }

    private fun statement(
        source: String,
        records: List<ImportRecord>,
        institution: String? = null,
    ): FileBatch {
        val placed =
            records.mapIndexed { index, record ->
                val row = SourceRow(0, index + 1)
                record.copy(lines = record.lines.map { line -> line.copy(rows = setOf(row), places = listOf(Place.Cell(0, row.row, 0))) })
            }
        return FileBatch(
            "$source.csv",
            placed.indices.associate { index -> SourceRow(0, index + 1) to listOf(source, "${index + 1}") },
            ImportBatch(SourceKey(source), producedAt = TIME.time, reading = Reading(source, institution = institution), records = placed),
            source.encodeToByteArray(),
        )
    }

    private fun record(
        own: String,
        other: String?,
        amount: String,
        day: Int,
        asset: AssetRecord = GBP,
        exchangedAt: Int? = null,
        gap: Boolean = false,
    ): ImportRecord {
        val value = BigDecimal(amount)
        val date = DAYS_FROM.plus(day, DateTimeUnit.DAY)
        return ImportRecord(
            exchangedAt?.let { EventTime.Exact(date.atStartOfDayIn(TimeZone.UTC) + it.seconds) } ?: EventTime.DateOnly(date),
            "Payment",
            lines =
                listOfNotNull(
                    line(Standing.Own, own, value, asset, exchangedAt != null),
                    line(Standing.Claimed, other, -value, asset, false).takeUnless { exchangedAt != null || (gap && other == null) },
                ),
            gaps = if (gap) listOf(Gap("Fee", GapKind.PART)) else emptyList(),
        )
    }

    private fun line(
        standing: Standing,
        account: String?,
        amount: BigDecimal,
        asset: AssetRecord,
        exchanged: Boolean,
    ) = ImportLine(
        standing,
        LineAccount.Reported(AccountRecord(listOfNotNull(account).map { Fact(it) }, emptyList())),
        asset,
        amount,
        setOf(SourceRow(0, 1)),
        listOf(Place.Cell(0, 1, 0)),
        exchanged = exchanged,
    )

    private companion object {
        const val HISTORIES = 60
        const val CHANGES = 30
        const val DAYS = 8
        const val EXCHANGE = "Exchange"
        val DAYS_FROM = LocalDate(2026, 12, 1)

        /** Two that add up to a third, and two a small fee apart. */
        val AMOUNTS = listOf("50", "50", "100", "101")

        /** The last two are the first ones misspelt, so that accounts look alike too. */
        val ACCOUNTS = listOf("Current", "Savings", "Card", "Curent", "Savings.")

        /** Statements of one account that overlap, and an exchange with a file for each currency, two of one of them. */
        val SOURCES =
            listOf("Current 1", "Current 2", "Savings 1", "Card 1", "$EXCHANGE 1 GBP", "$EXCHANGE 1 EUR", "$EXCHANGE 2 EUR")
        val DECISIONS = listOf("match-answer", "same-event", "void", "amount", "date", "gap", "undo")
        val ACTIONS =
            DECISIONS +
                listOf(
                    "read-again",
                    "preview",
                    "remove",
                    "restore",
                    "erase",
                    "merge",
                    "account-answer",
                    "rename",
                    "delete-account",
                    "location",
                )
        val GBP = currency("GBP")
        val EUR = currency("EUR")

        fun currency(code: String) = AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode(code))))
    }
}

package com.moneymanager.pages.todo

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.integrityProblems
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.db.unpairedDecisions
import com.moneymanager.core.engine.AnswerAccount
import com.moneymanager.core.engine.Edit
import com.moneymanager.core.engine.EntityKind
import com.moneymanager.core.engine.FileBatch
import com.moneymanager.core.engine.ImportRequest
import com.moneymanager.core.engine.QuestionKind
import com.moneymanager.core.engine.RequestDecision
import com.moneymanager.core.engine.TypedFact
import com.moneymanager.core.engine.TypedLine
import com.moneymanager.core.engine.TypedRecord
import com.moneymanager.core.engine.addLocalFolder
import com.moneymanager.core.engine.applyRequest
import com.moneymanager.core.engine.openGaps
import com.moneymanager.core.engine.requireSaved
import com.moneymanager.core.model.AccountRecord
import com.moneymanager.core.model.AssetIdentifier
import com.moneymanager.core.model.AssetRecord
import com.moneymanager.core.model.EventTime
import com.moneymanager.core.model.Fact
import com.moneymanager.core.model.Gap
import com.moneymanager.core.model.GapKind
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
import com.moneymanager.core.model.Unread
import com.moneymanager.core.sampledata.SampleSize
import com.moneymanager.core.sampledata.generateSampleData
import com.moneymanager.pages.parts.Outcome
import com.moneymanager.pages.parts.SaveOutcome
import com.moneymanager.pages.pay.MissingPayRef
import com.moneymanager.pages.pay.PaidWithoutRef
import com.moneymanager.test.core.db.TEST_DEVICE
import com.moneymanager.test.core.db.onTestDevice
import com.moneymanager.test.core.db.withTestLedger
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import com.moneymanager.pages.frame.Place as FramePlace

private val NOW = Instant.parse("2026-12-20T00:00:00Z")
private val TODAY = LocalDate(2026, 12, 20)

class ToDoPagesTest {
    private var later = 0L

    private fun time() = Instant.fromEpochMilliseconds(NOW.toEpochMilliseconds() + ++later).onTestDevice()

    private fun ledger(test: suspend (MoneyManagerDatabase, ToDoPages) -> Unit) =
        runTest {
            withTestLedger { ledger ->
                val database = ledger.database
                test(database, ToDoPages(ledger, { TODAY }) { time() })
                assertEquals(emptyList(), database.integrityProblems())
            }
        }

    private suspend fun ToDoPages.lines(): List<ToDoLine> = list(emptySet()).groups.flatMap { it.lines }

    private suspend fun ToDoPages.only(): QuestionPage = assertNotNull(question(lines().single().ref.question))

    private suspend fun ToDoPages.save(
        answer: Answer,
        page: QuestionPage,
    ) {
        val shown =
            page.said.map { it.transaction } +
                page.gap
                    ?.lines
                    .orEmpty()
                    .map { it.transaction }
        when (val outcome = answer(answer, shown)) {
            Outcome.Saved -> Unit
            is Outcome.Ask -> assertNull(outcome.preview.confirm())
            is Outcome.Refused -> error(outcome.why)
        }
    }

    @Test
    fun `an amount that is missing is typed and saved and the question goes`() =
        ledger { database, pages ->
            database.import(
                statement("Exchange", listOf(own("Exchange", "-100")), gap("Withdrawal fee")),
            )
            val page = pages.only()
            val form = assertNotNull(page.gap)
            assertEquals("What was the withdrawal fee?", page.title)
            assertNull(pages.typedAnswer(form, emptyMap(), null, null))
            assertNull(pages.typedAnswer(form, mapOf(form.lines.single().record to "x"), null, null))
            val typed = assertNotNull(pages.typedAnswer(form, mapOf(form.lines.single().record to "1.50"), null, null))
            pages.save(typed, page)
            assertTrue(pages.lines().isEmpty())
            assertTrue(database.openGaps().isEmpty())
            assertNull(pages.question(page.ref))
        }

    @Test
    fun `nothing missing answers a gap too`() =
        ledger { database, pages ->
            database.import(statement("Exchange", listOf(own("Exchange", "-100")), gap("Withdrawal fee")))
            val page = pages.only()
            pages.save(pages.nothingMissing(assertNotNull(page.gap)), page)
            assertTrue(database.openGaps().isEmpty())
        }

    @Test
    fun `sources that disagree are shown and one of them is believed`() =
        ledger { database, pages ->
            database.import(
                statement("Card", listOf(own("Card", "-50") + claimed("Hotel", "50")), reference = "R1"),
                statement("Hotel", listOf(own("Hotel", "51") + claimed("Card", "-51")), reference = "R1"),
            )
            val page = pages.only()
            assertEquals("The sources don't agree", page.title)
            assertEquals(2, page.said.size)
            val answer = page.answers.single { it.label == "Card.csv is right" }
            pages.save(answer, page)
            assertTrue(pages.lines().isEmpty())
        }

    @Test
    fun `two records that may be one are joined or kept apart`() =
        ledger { database, pages ->
            database.import(
                statement("Current", listOf(own("Current", "-100"))),
                statement("Savings", listOf(own("Savings", "100"))),
                statement("Card", listOf(own("Card", "100"))),
            )
            val page = pages.only()
            assertTrue(page.answers.size >= 3)
            pages.save(page.answers.last(), page)
            assertTrue(pages.lines().isEmpty())
        }

    @Test
    fun `rows that can't be read are left out once a person says so`() =
        ledger { database, pages ->
            database.import(
                FileBatch(
                    "Card.csv",
                    mapOf(SourceRow(0, 1) to listOf("Card", "?")),
                    ImportBatch(
                        SourceKey("Card"),
                        producedAt = NOW,
                        reading = Reading("Card"),
                        records = emptyList(),
                        unread = listOf(Unread(SourceRow(0, 1), "No rule gave it any lines")),
                    ),
                    "card".encodeToByteArray(),
                ),
            )
            val page = pages.only()
            assertEquals(QuestionKind.UNREADABLE, page.ref.kind)
            pages.save(page.answers.single(), page)
            assertTrue(pages.lines().isEmpty())
        }

    @Test
    fun `a correction that lost its target is given a new one`() =
        ledger { database, pages ->
            val spent = own("Card", "-50") + claimed("Hotel", "50")
            database.import(statement("Card", listOf(spent)))
            val record =
                database.reportQueries
                    .reportRecords()
                    .awaitAsList()
                    .single()
                    .id
            database
                .applyRequest(
                    ImportRequest(time = time(), decisions = listOf(RequestDecision.CorrectDescription(record, "A night away"))),
                ).requireSaved()
            database.import(statement("Card", listOf(spent, spent), start = 2))
            val page = pages.only()
            assertEquals(QuestionKind.LOST_DECISION, page.ref.kind)
            assertEquals(3, page.answers.size)
            pages.save(page.answers.first(), page)
            assertTrue(database.unpairedDecisions().isEmpty())
            assertTrue(pages.lines().isEmpty())
        }

    @Test
    fun `a question that is put off leaves the number and comes back when asked for`() =
        ledger { database, pages ->
            database.import(statement("Exchange", listOf(own("Exchange", "-100")), gap("Withdrawal fee")))
            val ref =
                pages
                    .lines()
                    .single()
                    .ref.question
            assertEquals(1, pages.number(emptySet()))
            pages.putOff(ref, PutOff.WEEK)
            assertEquals(0, pages.number(emptySet()))
            val list = pages.list(emptySet())
            assertTrue(list.groups.isEmpty())
            assertEquals(1, list.putOff.size)
            assertEquals(LocalDate(2026, 12, 27), assertNotNull(pages.question(ref)).putOffUntil)
            pages.askAgain(ref)
            assertEquals(1, pages.number(emptySet()))
        }

    @Test
    fun `the sample data asks questions and each has a page`() =
        ledger { database, pages ->
            generateSampleData(database, SampleSize(0), seed = 1, now = NOW)
            val list = pages.list(emptySet())
            assertEquals(list.number, pages.number(emptySet()))
            val lines = list.groups.flatMap { it.lines }
            assertTrue(lines.isNotEmpty())
            for (line in lines) {
                val page = assertIs<QuestionPage>(pages.question(line.ref.question))
                val toPay = page.said.any { it.opens is MissingPayRef || it.opens is PaidWithoutRef }
                assertTrue(page.gap != null || page.answers.isNotEmpty() || toPay, page.title)
            }
        }

    @Test
    fun `a card that no account has is given to one`() =
        ledger { database, pages ->
            generateSampleData(database, SampleSize(0), seed = 1, now = NOW)
            val line = pages.lines().single { it.title == "Whose card ends in 7721?" }
            val page = assertNotNull(pages.question(line.ref.question))
            pages.save(page.answers.first { it.label == "Monzo" }, page)
            assertTrue(pages.lines().none { it.title == line.title })
        }

    @Test
    fun `the gaps of one name on one account are one question`() =
        ledger { database, pages ->
            database.import(
                statement("Exchange", listOf(own("Exchange", "-100"), own("Exchange", "-200")), gap("Withdrawal fee")),
            )
            val page = pages.only()
            assertEquals(2, assertNotNull(page.gap).lines.size)
        }

    @Test
    fun `what another source suggests for a fee can be taken`() =
        ledger { database, pages ->
            database.import(
                statement("Exchange", listOf(own("Exchange", "-100")), gap("Withdrawal fee")),
                statement("Koinly", listOf(own("Exchange", "-99") + claimed("Wallet", "99")), comparison = "Koinly"),
            )
            val page = pages.only()
            val suggestion = assertNotNull(assertNotNull(page.gap).lines.single().suggestion)
            pages.save(suggestion, page)
            assertTrue(database.openGaps().isEmpty())
        }

    @Test
    fun `the other half of an exchange is typed with its asset which is not the one that was sent`() =
        ledger { database, pages ->
            database.import(
                statement("Shares", listOf(own("Shares", "1", "USD"))),
                statement("Broker", listOf(own("Broker", "-100")), listOf(Gap("What was bought", GapKind.EVENT))),
            )
            val page = pages.only()
            val form = assertNotNull(page.gap)
            val line = form.lines.single().record
            val sent = assertNotNull(form.sentAsset)
            val bought = form.assets.single { it.name == "USD" }.id
            assertNull(pages.typedAnswer(form, mapOf(line to "2"), null, null))
            assertNull(pages.typedAnswer(form, mapOf(line to "2"), null, sent))
            pages.save(assertNotNull(pages.typedAnswer(form, mapOf(line to "2"), null, bought)), page)
            assertTrue(database.openGaps().isEmpty())
        }

    @Test
    fun `a card is asked about once with all of its payments`() =
        ledger { database, pages ->
            generateSampleData(database, SampleSize(0), seed = 1, now = NOW)
            val cards = pages.lines().filter { it.title.startsWith("Whose card") }
            assertEquals(listOf("Whose card ends in 7721?"), cards.map { it.title })
            assertEquals("1 payment", cards.single().about)
        }

    @Test
    fun `a file that waits in a folder has a line for its reason and leads to sources`() =
        ledger { database, pages ->
            database.addLocalFolder("Statements", "/statements", TEST_DEVICE)
            val folder =
                database.queriesQueries
                    .folderList()
                    .awaitAsList()
                    .single()
                    .id
            for (name in listOf("a.csv", "b.csv")) {
                database.importFoldersQueries
                    .rememberNotAdded(folder, name, name, "1", "c".repeat(64), "r".repeat(64), "Two strategies fit it")
            }
            val group = pages.list(emptySet()).groups.single()
            assertEquals(ToDoPart.NOT_ADDED, group.part)
            assertEquals("2 files not added", group.lines.single().title)
            assertEquals(1, pages.number(emptySet()))
            val page = pages.only()
            assertEquals(listOf(FramePlace.SOURCES), page.leads.map { it.place })
        }

    @Test
    fun `what was typed and a later statement doesn't list is taken away or said to be right`() =
        ledger { database, pages ->
            database.import(statement("Current", listOf(own("Current", "-100"), own("Current", "-30")), days = listOf(1, 20)))
            val current = database.account("Current")
            val gbp = database.pound()
            database
                .applyRequest(
                    ImportRequest(
                        time = time(),
                        typed =
                            listOf(
                                TypedRecord(
                                    EventTime.DateOnly(LocalDate(2026, 12, 6)),
                                    "Cash",
                                    listOf(
                                        TypedLine(AnswerAccount.Known(current), gbp, BigDecimal("-40")),
                                        TypedLine(AnswerAccount.New("Wallet"), gbp, BigDecimal("40")),
                                    ),
                                ),
                            ),
                    ),
                ).requireSaved()
            // The statement of those days was there before it was typed, so it says nothing of it.
            assertTrue(pages.lines().isEmpty())
            database.import(
                statement("Current", listOf(own("Current", "-7"), own("Current", "-8")), days = listOf(5, 19), source = "Later"),
            )
            val page = pages.only()
            assertEquals(QuestionKind.NOT_LISTED, page.ref.kind)
            assertTrue(page.answers.any { it.label.startsWith("It is this one") })
            assertNotNull(database.cashTransactionId()?.let { pages.aboutTransaction(it) })
            pages.save(page.answers.single { it.label == "It is right" }, page)
            assertTrue(pages.lines().isEmpty())
        }

    @Test
    fun `an asset code that several assets have is asked once and its answer holds`() =
        ledger { database, pages ->
            database
                .applyRequest(
                    ImportRequest(
                        time = time(),
                        edits =
                            listOf("Terra", "Terra Classic").map {
                                Edit.Create(EntityKind.ASSET, it, listOf(TypedFact.AssetId(AssetIdentifier.Ticker("LUNA"))))
                            },
                    ),
                ).requireSaved()
            database.import(
                statement(
                    "Exchange",
                    listOf(own("Exchange", "-1", "LUNA"), own("Exchange", "-2", "LUNA")),
                    asset = { AssetIdentifier.ProviderCode("Exchange asset code", it) },
                ),
            )
            val page = pages.only()
            assertEquals(QuestionKind.WHICH_ASSET, page.ref.kind)
            assertEquals("Which LUNA is it?", page.title)
            // The list of transactions shows the event at its date, and leads to the same question.
            val waiting =
                database.queriesQueries
                    .setAsideList(Long.MAX_VALUE)
                    .awaitAsList()
                    .first()
            assertEquals(page.ref, pages.aboutEvent(waiting.event_record_id)?.question)
            assertEquals(
                listOf("Terra (LUNA)", "Terra Classic (LUNA)"),
                page.answers
                    .take(2)
                    .map { it.label }
                    .sorted(),
            )
            assertNotNull(pages.newAnswer(assertNotNull(page.new), "Terra 2"))
            pages.save(page.answers.first { it.label == "Terra (LUNA)" }, page)
            assertTrue(pages.lines().isEmpty())
        }

    @Test
    fun `an account that isn't in the app is made with the card`() =
        ledger { database, pages ->
            generateSampleData(database, SampleSize(0), seed = 1, now = NOW)
            val line = pages.lines().single { it.title == "Whose card ends in 7721?" }
            val page = assertNotNull(pages.question(line.ref.question))
            val new = assertNotNull(page.new)
            assertNull(pages.newAnswer(new, "  "))
            pages.save(assertNotNull(pages.newAnswer(new, "Everyday card")), page)
            assertTrue(pages.lines().none { it.title == line.title })
            assertNotNull(database.account("Everyday card"))
        }

    @Test
    fun `yes and it was a fee is one request`() =
        ledger { database, pages ->
            database.import(
                statement("Current", listOf(own("Current", "-101") + claimed("Savings", "101"))),
                statement("Savings", listOf(own("Savings", "100") + claimed("Current", "-100"))),
            )
            val page = pages.only()
            val comparison = assertNotNull(page.comparison)
            assertNull(comparison.cannot)
            val fee = page.answers.single { it.label.endsWith("was a fee") }
            assertEquals(1, fee.typed.size)
            pages.save(fee, page)
            assertTrue(pages.lines().isEmpty())
        }

    @Test
    fun `the account of the last answer is offered again`() =
        ledger { database, pages ->
            database.import(statement("Exchange", listOf(own("Exchange", "-100")), gap("Withdrawal fee")))
            database.import(statement("Bank", listOf(own("Bank", "-1"))))
            val bank = database.account("Bank")
            val page = pages.only()
            val form = assertNotNull(page.gap)
            assertNull(form.last)
            pages.save(assertNotNull(pages.typedAnswer(form, mapOf(form.lines.single().record to "1"), bank, null)), page)
            database.import(
                statement("Exchange", listOf(own("Exchange", "-300")), gap("Withdrawal fee"), source = "More"),
            )
            val next = assertNotNull(pages.only().gap)
            assertEquals(bank, next.last?.id)
        }

    @Test
    fun `an answer saved later can be undone`() =
        ledger { database, pages ->
            database.import(statement("Exchange", listOf(own("Exchange", "-100")), gap("Withdrawal fee")))
            val page = pages.only()
            val form = assertNotNull(page.gap)
            val shown = form.lines.map { it.transaction }
            var outcome = pages.saveLater(pages.nothingMissing(form), shown)
            if (outcome is SaveOutcome.Asks) outcome = outcome.confirm()
            val undo = assertNotNull(assertIs<SaveOutcome.Saved<List<String>>>(outcome).undo)
            assertTrue(database.openGaps().isEmpty())
            assertIs<SaveOutcome.Saved<List<String>>>(undo())
            assertEquals(1, database.openGaps().size)
        }

    @Test
    fun `parts longer than fifty are read in parts`() =
        ledger { database, pages ->
            database.import(
                statement("Exchange", List(60) { own("Exchange$it", "-100") }, gap("Withdrawal fee")),
            )
            val first = pages.list(emptySet()).groups.single { it.part == ToDoPart.NOT_SETTLED }
            assertEquals(60, first.total)
            assertEquals(50, first.lines.size)
            val more = pages.list(emptySet(), more = mapOf(ToDoPart.NOT_SETTLED to 50)).groups.single { it.part == ToDoPart.NOT_SETTLED }
            assertEquals(60, more.lines.size)
        }

    private suspend fun MoneyManagerDatabase.account(name: String): Long =
        queriesQueries
            .allAccountNames()
            .awaitAsList()
            .single { it.name == name }
            .id

    private suspend fun MoneyManagerDatabase.pound(): Long =
        queriesQueries
            .everyAsset()
            .awaitAsList()
            .first { it.symbol == "GBP" }
            .id

    private suspend fun MoneyManagerDatabase.cashTransactionId(): Long? =
        reportQueries
            .reportRecords()
            .awaitAsList()
            .firstOrNull { it.description == "Cash" }
            ?.let { ledgerQueries.recordTransaction(it.id).awaitAsOneOrNull() }

    private data class Line(
        val standing: Standing,
        val account: String?,
        val amount: String,
        val asset: String = "GBP",
    )

    @Test
    fun `pay that is not complete is one line of a job that is worth a look and leads to each hole`() =
        ledger { database, pages ->
            generateSampleData(database, SampleSize(0), seed = 1, now = NOW)
            val group = pages.list(emptySet()).groups.single { it.part == ToDoPart.WORTH_A_LOOK }
            val line = group.lines.single { it.title.endsWith("pay isn't complete") }
            assertEquals(
                1,
                pages
                    .list(emptySet())
                    .groups
                    .flatMap { it.lines }
                    .count { it.title == line.title },
            )
            val page = assertNotNull(pages.question(line.ref.question))
            assertTrue(page.said.isNotEmpty())
            assertTrue(page.said.all { it.opens is MissingPayRef || it.opens is PaidWithoutRef })
        }

    private fun own(
        account: String,
        amount: String,
        asset: String = "GBP",
    ) = listOf(Line(Standing.Own, account, amount, asset))

    private fun claimed(
        account: String,
        amount: String,
    ) = listOf(Line(Standing.Claimed, account, amount))

    private fun gap(name: String) = listOf(Gap(name, GapKind.PART))

    private fun statement(
        name: String,
        records: List<List<Line>>,
        gaps: List<Gap> = emptyList(),
        start: Int = 1,
        reference: String? = null,
        comparison: String? = null,
        days: List<Int> = emptyList(),
        asset: (String) -> AssetIdentifier = { AssetIdentifier.CurrencyCode(it) },
        source: String = name,
    ) = FileBatch(
        "$source.csv",
        records.indices.associate { SourceRow(0, it + start) to listOf(source, "${it + start}") },
        ImportBatch(
            SourceKey(source),
            comparison,
            producedAt = NOW,
            reading = Reading(source),
            records =
                records.mapIndexed { index, lines ->
                    // A record that names nobody else claims an unidentified other side, as a statement does.
                    val all =
                        if (lines.size > 1) {
                            lines
                        } else {
                            lines + Line(Standing.Claimed, null, (-BigDecimal(lines.single().amount)).toString(), lines.single().asset)
                        }
                    ImportRecord(
                        EventTime.DateOnly(LocalDate(2026, 12, days.getOrElse(index) { 1 })),
                        "Movement",
                        identifiers = setOfNotNull(reference?.let { TransactionIdentifier("reference", it) }),
                        lines =
                            all.map {
                                ImportLine(
                                    it.standing,
                                    LineAccount.Reported(AccountRecord(listOfNotNull(it.account).map(::Fact), emptyList())),
                                    AssetRecord(identifiers = listOf(Fact(asset(it.asset)))),
                                    BigDecimal(it.amount),
                                    setOf(SourceRow(0, index + start)),
                                    listOf(Place.Cell(0, index + start, 0)),
                                )
                            },
                        gaps = gaps,
                    )
                },
        ),
        source.encodeToByteArray(),
    )

    private suspend fun MoneyManagerDatabase.import(vararg files: FileBatch) =
        applyRequest(ImportRequest(files.toList(), time())).requireSaved()
}

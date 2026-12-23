package com.moneymanager.pages.todo

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.integrityProblems
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.db.unpairedDecisions
import com.moneymanager.core.db.withInMemoryLedger
import com.moneymanager.core.engine.FileBatch
import com.moneymanager.core.engine.ImportRequest
import com.moneymanager.core.engine.QuestionKind
import com.moneymanager.core.engine.RequestDecision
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
import com.moneymanager.test.core.db.onTestDevice
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val NOW = Instant.parse("2026-12-20T00:00:00Z")
private val TODAY = LocalDate(2026, 12, 20)

class ToDoPagesTest {
    private var later = 0L

    private fun time() = Instant.fromEpochMilliseconds(NOW.toEpochMilliseconds() + ++later).onTestDevice()

    private fun ledger(test: suspend (MoneyManagerDatabase, ToDoPages) -> Unit) =
        runTest {
            withInMemoryLedger { database ->
                test(database, ToDoPages(database, { TODAY }) { time() })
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
                assertTrue(page.gap != null || page.answers.isNotEmpty(), page.title)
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

    private data class Line(
        val standing: Standing,
        val account: String?,
        val amount: String,
        val asset: String = "GBP",
    )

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
        source: String,
        records: List<List<Line>>,
        gaps: List<Gap> = emptyList(),
        start: Int = 1,
        reference: String? = null,
        comparison: String? = null,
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
                        EventTime.DateOnly(LocalDate(2026, 12, 1)),
                        "Movement",
                        identifiers = setOfNotNull(reference?.let { TransactionIdentifier("reference", it) }),
                        lines =
                            all.map {
                                ImportLine(
                                    it.standing,
                                    LineAccount.Reported(AccountRecord(listOfNotNull(it.account).map(::Fact), emptyList())),
                                    AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode(it.asset)))),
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

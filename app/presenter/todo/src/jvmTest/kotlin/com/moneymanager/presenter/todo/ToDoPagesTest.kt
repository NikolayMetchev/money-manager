package com.moneymanager.presenter.todo

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.unpairedDecisions
import com.moneymanager.database.writer.write
import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.Gap
import com.moneymanager.domain.model.GapKind
import com.moneymanager.domain.model.ImportBatch
import com.moneymanager.domain.model.Reading
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.Unread
import com.moneymanager.importengineapi.AnswerAccount
import com.moneymanager.importengineapi.Edit
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.QuestionKind
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.importengineapi.TypedLine
import com.moneymanager.importengineapi.TypedRecord
import com.moneymanager.importer.addEntityFacts
import com.moneymanager.importer.addLocalFolder
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.createEntity
import com.moneymanager.importer.entities
import com.moneymanager.importer.openGaps
import com.moneymanager.importer.rememberNotAdded
import com.moneymanager.importer.requireSaved
import com.moneymanager.presenter.imports.SourceRowRef
import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.presenter.pay.MissingPayRef
import com.moneymanager.presenter.pay.PaidWithoutRef
import com.moneymanager.query.RowPosition
import com.moneymanager.query.SetupQueries
import com.moneymanager.query.SourceSpot
import com.moneymanager.sampledata.SampleSize
import com.moneymanager.sampledata.generateSampleData
import com.moneymanager.test.database.TEST_DEVICE
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import com.moneymanager.presenter.core.Place as FramePlace

class ToDoPagesTest : ToDoWorld() {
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
    fun `a person sees only the questions about their accounts`() =
        ledger { database, pages ->
            database.import(statement("Exchange", listOf(own("Exchange", "-100")), gap("Withdrawal fee")))
            val exchange = database.entities(EntityKind.ACCOUNT).single { it.name == "Exchange" }.id
            val jo = database.createEntity(EntityKind.PERSON, "Jo Bloggs", time())
            val sam = database.createEntity(EntityKind.PERSON, "Sam Elm", time())
            database.addEntityFacts(exchange, listOf(TypedFact.Owner(jo)), time())

            assertEquals(1, pages.number(setOf(jo)))
            assertEquals(0, pages.number(setOf(sam)))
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
    fun `payments of one day that read the same are questions of their own`() =
        ledger { database, pages ->
            // The last two are alike in their amounts too.
            for ([index, sent] in listOf("50", "60", "60").withIndex()) {
                val received = "${sent}1"
                database.import(
                    statement("Card", listOf(own("Card", "-$sent") + claimed("Hotel", sent)), reference = "R$index", source = "c$index"),
                    statement(
                        "Hotel",
                        listOf(own("Hotel", received) + claimed("Card", "-$received")),
                        reference = "R$index",
                        source = "h$index",
                    ),
                )
            }
            val lines = pages.lines()
            assertEquals(3, lines.map { it.ref }.distinct().size, "$lines")
            val events =
                database.read.queriesQueries
                    .setAsideList(Long.MAX_VALUE)
                    .awaitAsList()
                    .map { it.event_record_id }
                    .distinct()
            assertEquals(lines.map { it.ref }.toSet(), events.map { pages.aboutEvent(it) }.toSet())
            val said = lines.map { line -> assertNotNull(pages.question(line.ref.question)).said.map { it.opens } }
            assertEquals(3, said.distinct().size, "each opens its own")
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
            assertTrue(page.said.all { it.date == "1 Dec 2026" })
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
            val row = page.said.single()
            assertEquals("Row 2", row.words)
            assertEquals(SourceSpot.Row(RowPosition(0, 1)), assertIs<SourceRowRef>(row.opens).at)
            pages.save(page.answers.single(), page)
            assertTrue(pages.lines().isEmpty())
        }

    @Test
    fun `a correction that lost its target is given a new one`() =
        ledger { database, pages ->
            val spent = own("Card", "-50") + claimed("Hotel", "50")
            database.import(statement("Card", listOf(spent)))
            val record =
                database.read.reportQueries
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
    fun `files waiting in a folder can be ignored individually`() =
        ledger { database, pages ->
            database.addLocalFolder("Statements", "/statements", TEST_DEVICE)
            val folder =
                database.read.queriesQueries
                    .folderList()
                    .awaitAsList()
                    .single()
                    .id
            val reason = "Not a readable PDF (password protected)"
            for (name in listOf("a.pdf", "b.pdf")) {
                database.write.importFoldersQueries
                    .rememberNotAdded(folder, name, name, "1", "c".repeat(64), "r".repeat(64), reason)
            }
            val group = pages.list(emptySet()).groups.single()
            assertEquals(ToDoPart.NOT_ADDED, group.part)
            assertEquals("2 files not added", group.lines.single().title)
            assertEquals(1, pages.number(emptySet()))
            val page = pages.only()
            assertEquals(listOf(FramePlace.SOURCES), page.leads.map { it.place })
            assertEquals(listOf("Ignore Statements/a.pdf", "Ignore Statements/b.pdf"), page.answers.map { it.label })
            assertIs<SaveOutcome.Saved<*>>(pages.answer(page.answers.first(), emptyList()))
            database.rememberNotAdded(folder, "a.pdf", "a.pdf", "1", "c".repeat(64), "r".repeat(64), reason)
            val remaining = pages.only()
            assertEquals("1 file not added", remaining.title)
            assertEquals("Ignore file", remaining.answers.single().label)
            assertIs<SaveOutcome.Saved<List<String>>>(pages.saveLater(remaining.answers.single(), emptyList()))
            assertEquals(0, pages.number(emptySet()))
            assertEquals(
                listOf("a.pdf", "b.pdf"),
                SetupQueries(database).folders().single().skipped,
            )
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
                database.read.queriesQueries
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
    fun `some payments of a name go to one account and the rest are still asked about`() =
        ledger { database, pages ->
            database
                .applyRequest(
                    ImportRequest(
                        time = time(),
                        edits =
                            listOf(EntityKind.PERSON, EntityKind.ACCOUNT, EntityKind.ACCOUNT).map { Edit.Create(it, "Jo Bloggs") },
                    ),
                ).requireSaved()
            database.import(
                statement(
                    "Current",
                    listOf("-10", "-20", "-20", "-30").map { own("Current", it) + claimed("Jo Bloggs", it.removePrefix("-")) },
                    days = listOf(1, 2, 2, 3),
                ),
            )
            // Saver's receipts are already paired with two of the payments.
            database.import(
                statement(
                    "Saver",
                    listOf(own("Saver", "10") + claimed("Current", "-10"), own("Saver", "20") + claimed("Current", "-20")),
                    days = listOf(1, 2),
                ),
            )
            val page = pages.only()
            assertEquals("Which account is Jo Bloggs?", page.title)
            val split = assertNotNull(page.split)
            assertTrue(split.open)
            assertEquals(listOf("-20", "-30"), split.lines.map { it.amount.number.replace('−', '-') })
            assertEquals(listOf("Paid from Current"), split.groups.map { it.label })
            assertEquals("", page.answers.single { it.label == "Saver" }.detail)

            assertNull(pages.splitAnswer(split, emptySet(), split.accounts.first()))
            val given = assertNotNull(pages.splitAnswer(split, setOf(split.lines.first().line), null, "Joint"))
            assertEquals("Give 1 payment to Joint", given.label)
            pages.save(given, page)

            val rest = pages.only()
            assertEquals("Which account is Jo Bloggs?", rest.title)
            assertEquals(1, rest.said.size)
            assertNull(rest.split)
        }

    @Test
    fun `one free receipt can suggest only one of two equal payments`() =
        ledger { database, pages ->
            database
                .applyRequest(
                    ImportRequest(
                        time = time(),
                        edits =
                            listOf(
                                Edit.Create(EntityKind.PERSON, "Jo Bloggs"),
                                Edit.Create(EntityKind.ACCOUNT, "Jo Bloggs"),
                                Edit.Create(EntityKind.ACCOUNT, "Jo Bloggs"),
                                Edit.Create(EntityKind.ACCOUNT, "Interest"),
                            ),
                    ),
                ).requireSaved()
            database.import(
                statement("Current", listOf(own("Current", "-20") + claimed("Jo Bloggs", "20"))),
                statement("Joint", listOf(own("Joint", "-20") + claimed("Jo Bloggs", "20"))),
                statement("Saver", listOf(own("Saver", "20") + claimed("Interest", "-20"))),
            )

            val page = pages.lines().single { it.title == "Which account is Jo Bloggs?" }
            val question = assertNotNull(pages.question(page.ref.question))
            val split = assertNotNull(question.split)
            assertEquals(2, split.lines.size)
            assertEquals(
                1,
                split.groups
                    .single { it.label == "Also in Saver the same day" }
                    .lines.size,
            )
            assertEquals("Has one of these amounts on the same day", question.answers.single { it.label == "Saver" }.detail)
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

    private suspend fun LedgerDatabase.account(name: String): Long =
        read.queriesQueries
            .allAccountNames()
            .awaitAsList()
            .single { it.name == name }
            .id

    private suspend fun LedgerDatabase.pound(): Long =
        read.queriesQueries
            .everyAsset()
            .awaitAsList()
            .first { it.symbol == "GBP" }
            .id

    private suspend fun LedgerDatabase.cashTransactionId(): Long? =
        read.reportQueries
            .reportRecords()
            .awaitAsList()
            .firstOrNull { it.description == "Cash" }
            ?.let { read.ledgerQueries.recordTransaction(it.id).awaitAsOneOrNull() }
}

package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.DecisionKind
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.integrityProblems
import com.moneymanager.database.unpairedDecisions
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
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.QuestionKind
import com.moneymanager.importengineapi.QuestionRef
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.observationmatcher.UNIDENTIFIED
import com.moneymanager.observationmatcher.plain
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/** What To do asks of the engine: a no that holds, lost decisions, questions left or put off, and suggested answers. */
class ToDoDecisionsTest {
    @Test
    fun `saying no to are these one ends the question`() =
        ledger { database ->
            database.import(
                statement("Current", own("Current", "-100")),
                statement("Savings", own("Savings", "100")),
                statement("Card", own("Card", "100")),
            )
            val records = listOf("Current", "Savings", "Card").map { database.recordIn(it) }
            val [current, savings, card] = records
            assertTrue(database.suggestions().matches.isNotEmpty())

            database.decide(RequestDecision.SameEvent(current, savings, false))
            // Only one of the two is left to be the other side, so they are joined and nothing is asked.
            assertEquals(emptyList(), database.suggestions().matches)
            assertEquals(database.transactionOf(current), database.transactionOf(card))
            assertNotEquals(database.transactionOf(current), database.transactionOf(savings))

            database.decide(RequestDecision.SameEvent(current, card, false))
            assertEquals(emptyList(), database.suggestions().matches)
            assertEquals(3, records.map { database.transactionOf(it) }.distinct().size)
        }

    @Test
    fun `records that differ are one event once nobody knows the difference`() =
        ledger { database ->
            database.import(
                statement("Current", own("Current", "-101") + claimed("Savings", "101")),
                statement("Savings", own("Savings", "100") + claimed("Current", "-100")),
            )
            val current = database.recordIn("Current")
            val savings = database.recordIn("Savings")
            val yes = RequestDecision.SameEvent(current, savings, true)
            assertTrue(database.applyRequest(ImportRequest(time = TIME, decisions = listOf(yes))).problems.isNotEmpty())

            database.decide(yes, RequestDecision.DifferenceUnknown(current))
            assertEquals(database.transactionOf(current), database.transactionOf(savings))
            assertEquals(mapOf("Current" to "-101", "Savings" to "100", UNIDENTIFIED to "1"), database.legsOf(current))
        }

    @Test
    fun `a lost decision is kept with both its ends and can be given a new target or forgotten`() =
        ledger { database ->
            database.import(statement("Card", own("Card", "-50") + claimed("Hotel", "50")))
            val record = database.recordIn("Card")
            val lines =
                database.read.ledgerQueries
                    .recordLines(record)
                    .awaitAsList()
            database.decide(*lines.map { RequestDecision.CorrectAmounts(mapOf(it.id to BigDecimal(it.amount).scaled())) }.toTypedArray())
            database.decide(RequestDecision.CorrectDescription(record, "A night away"))
            // Two rows that look the same: nothing says which of them the decisions were about.
            database.import(
                statement("Card", own("Card", "-50") + claimed("Hotel", "50"), own("Card", "-50") + claimed("Hotel", "50"), start = 2),
            )
            val lost = database.unpairedDecisions()
            assertEquals(3, lost.size)
            assertTrue(lost.all { it.content.record.description == "Movement" && it.content.lines.size == 2 })
            val words =
                lost.single {
                    it.content.decided
                        .single()
                        .kind == DecisionKind.DESCRIPTION
                }
            assertEquals(
                "A night away",
                words.content.decided
                    .single()
                    .value,
            )
            val candidates = database.lostDecisionCandidates(words.decision, 5)
            assertEquals(2, candidates.size)

            val amounts = lost - words
            database.decide(*amounts.map { RequestDecision.Reapply(it.decision, candidates.first()) }.toTypedArray())
            assertEquals(listOf(words.decision), database.unpairedDecisions().map { it.decision })
            assertEquals(mapOf("Card" to "-47", "Hotel" to "47"), database.legsOf(candidates.first()))

            database.decide(RequestDecision.Reapply(words.decision, candidates.first()))
            val change = database.lastChange()
            assertEquals(emptyList(), database.unpairedDecisions())
            // Undoing that brings the question back.
            database.applyRequest(database.undoRequest(change, TIME)).requireSaved()
            val again = database.unpairedDecisions().single()
            assertEquals(words.content, again.content)

            database.decide(RequestDecision.Withdraw(again.decision))
            assertEquals(emptyList(), database.unpairedDecisions())
        }

    @Test
    fun `a lost time and a lost side of an exchange are made again`() =
        ledger { database ->
            database.import(statement("Card", own("Card", "-50") + claimed("Hotel", "50")))
            val record = database.recordIn("Card")
            val line =
                database.read.ledgerQueries
                    .recordLines(record)
                    .awaitAsList()
                    .first()
            val time = EventTime.Exact(Instant.parse("2026-12-01T09:30:00Z"))
            database.decide(RequestDecision.CorrectDate(record, time), RequestDecision.Exchanged(line.id))
            database.import(
                statement("Card", own("Card", "-50") + claimed("Hotel", "50"), own("Card", "-50") + claimed("Hotel", "50"), start = 2),
            )
            val lost = database.unpairedDecisions()
            assertEquals(
                setOf(DecisionKind.DATE, DecisionKind.EXCHANGED),
                lost
                    .map {
                        it.content.decided
                            .single()
                            .kind
                    }.toSet(),
            )
            val target = database.lostDecisionCandidates(lost.first().decision, 1).single()
            database.decide(*lost.map { RequestDecision.Reapply(it.decision, target) }.toTypedArray())
            assertEquals(emptyList(), database.unpairedDecisions())
            val moved =
                database.read.decisionsQueries
                    .timestampsInForce()
                    .awaitAsList()
                    .single()
            assertEquals(time.instant.toEpochMilliseconds(), moved.timestamp)
            assertEquals(0L, moved.date_only)
            assertEquals(
                1,
                database.read.decisionsQueries
                    .exchangesInForce()
                    .awaitAsList()
                    .size,
            )
        }

    @Test
    fun `a lost pair of records keeps the other one`() =
        ledger { database ->
            database.import(statement("Current", own("Current", "-100")), statement("Savings", own("Savings", "100")))
            val current = database.recordIn("Current")
            val savings = database.recordIn("Savings")
            database.decide(RequestDecision.SameEvent(savings, current, false))
            database.import(statement("Current", own("Current", "-100"), own("Current", "-100"), start = 2))
            val lost = database.unpairedDecisions().single()
            assertEquals(current, assertNotNull(lost.content.other).record.recordId)
            val target = database.lostDecisionCandidates(lost.decision, 1).single()
            // The record it was said of is still there, so what is offered is for the one that went.
            assertEquals(savings, lost.content.record.recordId)
            database.decide(RequestDecision.Reapply(lost.decision, savings, other = target))
            assertNotEquals(database.transactionOf(savings), database.transactionOf(target))
        }

    @Test
    fun `a question can be left as it is and put off`() =
        ledger { database ->
            val question = unreadableQuestion(SourceKey("Card"), "No rule gave it any lines")
            database.decide(RequestDecision.CloseQuestion(question))
            val change = database.lastChange()
            assertEquals(setOf(question), database.closedQuestions())
            database.applyRequest(database.undoRequest(change, TIME)).requireSaved()
            assertEquals(emptySet(), database.closedQuestions())

            val gap = QuestionRef(QuestionKind.GAP, "Withdrawal fee\nExchange")
            val mark =
                database.read.ledgerQueries
                    .mark()
                    .awaitAsOne()
            val today = LocalDate(2026, 12, 1)
            database.putOffQuestion(gap, LocalDate(2026, 12, 8), today)
            assertNotEquals(
                mark,
                database.read.ledgerQueries
                    .mark()
                    .awaitAsOne(),
            )
            assertEquals(mapOf(gap to LocalDate(2026, 12, 8)), database.putOffQuestions(today))
            assertEquals(emptyMap(), database.putOffQuestions(LocalDate(2026, 12, 8)))
            database.askQuestionAgain(gap)
            assertEquals(emptyMap(), database.putOffQuestions(today))
        }

    @Test
    fun `the other half of an exchange is suggested`() =
        ledger { database ->
            val spent = own("Broker", "-100", exchanged = true)
            database.import(
                statement("Broker money", spent, gaps = listOf(Gap("What was bought", GapKind.PART))),
                statement("Broker shares", own("Broker", "2", asset = "USD")),
            )
            val suggestion = database.suggestedAnswers().single()
            assertEquals(database.recordIn("Broker shares"), suggestion.from)
            assertEquals(listOf("2"), suggestion.lines.map { it.amount.plain() })
        }

    @Test
    fun `what a comparison lists of what arrived is suggested`() =
        ledger { database ->
            database.import(
                statement("Exchange", own("Exchange", "-100"), gaps = listOf(Gap("Withdrawal fee", GapKind.PART))),
                statement("Koinly", own("Exchange", "-100") + claimed("Exchange wallet", "100"), comparison = "Koinly"),
                statement("Tracker", own("Exchange", "-99") + claimed("Wallet", "99"), comparison = "Tracker"),
            )
            // Only the comparison that lists less arriving than was sent says what the fee was.
            val suggestion = database.suggestedAnswers().single()
            assertEquals(listOf("99", "1"), suggestion.lines.map { it.amount.plain() })
            assertEquals(AnswerAccount.Unknown, suggestion.lines.first().account)
        }

    /** The amount less three, as a person who was charged less would type it. */
    private fun BigDecimal.scaled() = if (this > BigDecimal.ZERO) this - BigDecimal("3") else this + BigDecimal("3")

    private fun own(
        account: String,
        amount: String,
        asset: String = "GBP",
        exchanged: Boolean = false,
    ) = listOf(Line(Standing.Own, account, amount, asset, exchanged))

    private fun claimed(
        account: String,
        amount: String,
    ) = listOf(Line(Standing.Claimed, account, amount, "GBP", false))

    private data class Line(
        val standing: Standing,
        val account: String?,
        val amount: String,
        val asset: String,
        val exchanged: Boolean,
    )

    private fun statement(
        source: String,
        vararg records: List<Line>,
        gaps: List<Gap> = emptyList(),
        start: Int = 1,
        comparison: String? = null,
    ) = FileBatch(
        "$source.csv",
        records.indices.associate { SourceRow(0, it + start) to listOf(source, "${it + start}") },
        ImportBatch(
            SourceKey(source),
            comparison,
            producedAt = TIME.time,
            reading = Reading(source),
            records =
                records.mapIndexed { index, lines ->
                    // A record that names nobody else claims an unidentified other side, as a statement does.
                    val all =
                        if (lines.size > 1 || lines.single().exchanged) {
                            lines
                        } else {
                            val only = lines.single()
                            lines + Line(Standing.Claimed, null, (-BigDecimal(only.amount)).plain(), only.asset, false)
                        }
                    ImportRecord(
                        EventTime.DateOnly(DAY),
                        "Movement",
                        lines =
                            all.map {
                                ImportLine(
                                    it.standing,
                                    LineAccount.Reported(AccountRecord(listOfNotNull(it.account).map(::Fact), emptyList())),
                                    AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode(it.asset)))),
                                    BigDecimal(it.amount),
                                    setOf(SourceRow(0, index + start)),
                                    listOf(Place.Cell(0, index + start, 0)),
                                    exchanged = it.exchanged,
                                )
                            },
                        gaps = gaps,
                    )
                },
        ),
        source.encodeToByteArray(),
    )

    private fun ledger(test: suspend (LedgerDatabase) -> Unit) =
        runTest {
            withInMemoryLedger { database ->
                test(database)
                assertEquals(emptyList(), database.integrityProblems())
            }
        }

    private suspend fun LedgerDatabase.import(vararg files: FileBatch) = applyRequest(ImportRequest(files.toList(), TIME)).requireSaved()

    private suspend fun LedgerDatabase.decide(vararg decisions: RequestDecision) =
        applyRequest(ImportRequest(time = TIME, decisions = decisions.toList())).requireSaved()

    private suspend fun LedgerDatabase.recordIn(file: String): Long {
        val source =
            read.reportQueries
                .reportSources()
                .awaitAsList()
                .single { it.name == "$file.csv" }
                .source_id
        return read.reportQueries
            .reportRecords()
            .awaitAsList()
            .single { it.source_id == source }
            .id
    }

    private suspend fun LedgerDatabase.lastChange() =
        read.queriesQueries
            .changeList(Long.MAX_VALUE, 0, 1)
            .awaitAsList()
            .single()
            .id

    private suspend fun LedgerDatabase.transactionOf(record: Long) = read.ledgerQueries.recordTransaction(record).awaitAsOne()

    private suspend fun LedgerDatabase.legsOf(record: Long): Map<String, String> =
        read.ledgerQueries
            .transactionLegsWithAccounts(transactionOf(record))
            .awaitAsList()
            .groupBy({ it.account }, { BigDecimal(it.amount) })
            .mapValues { [_, amounts] -> amounts.fold(BigDecimal.ZERO) { sum, amount -> sum + amount }.plain() }

    private companion object {
        val DAY = LocalDate(2026, 12, 1)
    }
}

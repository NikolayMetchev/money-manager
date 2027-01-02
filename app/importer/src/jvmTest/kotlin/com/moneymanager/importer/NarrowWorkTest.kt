package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.importengineapi.AnswerAccount
import com.moneymanager.importengineapi.Edit
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importengineapi.TypedLine
import com.moneymanager.importengineapi.TypedRecord
import com.moneymanager.sampledata.SAMPLE_DEVICE
import com.moneymanager.sampledata.SampleSize
import com.moneymanager.sampledata.generateSampleData
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * A change that brings no file or download reads, works out and reports only what it reaches. Here each request of a long made-up
 * series is also worked out whole, which the engine compares (see [NarrowWork]).
 */
class NarrowWorkTest {
    @BeforeTest
    fun compare() {
        NarrowWork.comparedWithWhole = true
    }

    @AfterTest
    fun stopComparing() {
        NarrowWork.comparedWithWhole = false
    }

    @Test
    fun `changes of every sort to the sample data are as when everything is worked out`() =
        runTest(timeout = 20.minutes) {
            withInMemoryLedger { database ->
                generateSampleData(database, SampleSize.SMALL, SEED, NOW)
                val random = Random(SEED)
                var saved = 0
                val ready = mutableSetOf<Int>()
                // Every other one is kept, so that the next starts from something else.
                for (step in 0 until STEPS) {
                    val preview = database.somethingToChange(random, step)?.let { database.previewRequest(it) }
                    if (preview?.report?.status != RequestStatus.READY) continue
                    ready += step % KINDS
                    if (step % 2 == 0 && preview.confirm().status == RequestStatus.SAVED) saved++
                }
                assertTrue(saved > STEPS / 5, "Only $saved were saved")
                assertTrue(ready.containsAll(TYPING_KINDS), "Only $ready were ready")
            }
        }

    private suspend fun LedgerDatabase.somethingToChange(
        random: Random,
        step: Int,
    ): ImportRequest? {
        val at = ChangeStamp(NOW + (step + 1).days, SAMPLE_DEVICE)
        val accounts = listedEntities(EntityKind.ACCOUNT)
        val assets = listedEntities(EntityKind.ASSET)
        val records =
            read.reportQueries
                .reportRecords()
                .awaitAsList()
                .map { it.id }
        val lines =
            read.ledgerQueries
                .matchingLineAccounts()
                .awaitAsList()
                .map { it.record_line_id }
        val merges = testReads.decisionReadsQueries.activeDecisions().awaitAsList()

        fun account() = accounts.random(random).first
        return when (step % KINDS) {
            0 -> {
                ImportRequest(time = at, edits = listOf(Edit.Merge(account(), account())))
            }

            1 -> {
                ImportRequest(time = at, edits = listOf(Edit.Rename(account(), "Renamed $step")))
            }

            2 -> {
                decided(at, RequestDecision.Void(records.random(random), "typed twice"))
            }

            3 -> {
                merges.randomOrNull(random)?.let { decided(at, RequestDecision.Withdraw(it)) }
            }

            4 -> {
                decided(at, RequestDecision.CorrectAccount(lines.random(random), AnswerAccount.Known(account())))
            }

            5 -> {
                decided(at, RequestDecision.CorrectAccount(lines.random(random), AnswerAccount.New("New $step")))
            }

            6 -> {
                decided(at, RequestDecision.CorrectAsset(lines.random(random), assets.random(random).first))
            }

            7 -> {
                decided(at, RequestDecision.SameEvent(records.random(random), records.random(random), random.nextBoolean()))
            }

            8 -> {
                ImportRequest(time = at, edits = listOf(Edit.Merge(assets.random(random).first, assets.random(random).first)))
            }

            9 -> {
                ImportRequest(time = at, edits = listOf(Edit.NotSame(account(), account())))
            }

            10 -> {
                decided(at, RequestDecision.CorrectDescription(records.random(random), "Said again $step"))
            }

            11 -> {
                decided(at, RequestDecision.Happened(records.random(random)))
            }

            12 -> {
                typing(at, typed(random, AnswerAccount.Known(account()), AnswerAccount.Known(account()), assets.random(random).first))
            }

            13 -> {
                typing(at, typed(random, AnswerAccount.Known(account()), AnswerAccount.New("Typed $step"), assets.random(random).first))
            }

            14 -> {
                changedTyped(at, random)
            }

            15 -> {
                repeated(at, random)
            }

            16 -> {
                typingTwo(at, random, accounts, assets).copy(edits = listOf(Edit.Rename(account(), "Renamed while typing $step")))
            }

            else -> {
                typingTwo(at, random, accounts, assets)
                    .copy(decisions = listOf(RequestDecision.Void(records.random(random), "typed twice")))
            }
        }
    }

    private fun typing(
        at: ChangeStamp,
        record: TypedRecord,
    ) = ImportRequest(time = at, typed = listOf(record))

    private fun typed(
        random: Random,
        from: AnswerAccount,
        to: AnswerAccount,
        asset: Long,
        date: LocalDate = LocalDate(2026, 1, 1 + random.nextInt(28)),
        amount: BigDecimal = BigDecimal("${1 + random.nextInt(100)}"),
    ) = TypedRecord(EventTime.DateOnly(date), "Typed", listOf(TypedLine(from, asset, -amount), TypedLine(to, asset, amount)))

    private fun typingTwo(
        at: ChangeStamp,
        random: Random,
        accounts: List<Pair<Long, String>>,
        assets: List<Pair<Long, String>>,
    ): ImportRequest {
        fun account() = AnswerAccount.Known(accounts.random(random).first)
        return ImportRequest(time = at, typed = List(2) { typed(random, account(), account(), assets.random(random).first) })
    }

    /** Another amount for a record that was typed before. */
    private suspend fun LedgerDatabase.changedTyped(
        at: ChangeStamp,
        random: Random,
    ): ImportRequest? {
        val source =
            read.reportQueries
                .reportTypedSources()
                .awaitAsList()
                .randomOrNull(random) ?: return null
        val key = SourceKey("typed:$source")
        val content = typedContent(source, Long.MAX_VALUE) ?: return null
        val lines = content.lines.map { it.copy(amount = it.amount * BigDecimal("2")) }
        return typing(at, content.copy(lines = lines, key = key))
    }

    /** What a stored transaction already says, typed again, so that the two are matched. */
    private suspend fun LedgerDatabase.repeated(
        at: ChangeStamp,
        random: Random,
    ): ImportRequest? {
        val legs =
            read.reportQueries
                .reportLegs()
                .awaitAsList()
                .groupBy { it.transaction_id }
                .values
                .filter { legs -> legs.size == 2 && legs.all { it.account_id != null && it.asset_id != null } }
                .randomOrNull(random) ?: return null
        val [from, to] = legs.sortedBy { BigDecimal(it.amount) }
        return typing(
            at,
            typed(
                random,
                AnswerAccount.Known(checkNotNull(from.account_id)),
                AnswerAccount.Known(checkNotNull(to.account_id)),
                checkNotNull(to.asset_id),
                LocalDate.parse(to.event_date),
                BigDecimal(to.amount),
            ),
        )
    }

    private fun decided(
        at: ChangeStamp,
        decision: RequestDecision,
    ) = ImportRequest(time = at, decisions = listOf(decision))

    private companion object {
        const val SEED = 1254
        const val STEPS = 108
        const val KINDS = 18
        val NOW = Instant.parse("2026-12-20T00:00:00Z")
        val TYPING_KINDS = (12 until KINDS).toList()
    }
}

package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.importengineapi.AnswerAccount
import com.moneymanager.importengineapi.Edit
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.sampledata.SAMPLE_DEVICE
import com.moneymanager.sampledata.SampleSize
import com.moneymanager.sampledata.generateSampleData
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * A change that brings no source reads, works out and reports only what it reaches. Here each request of a long made-up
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
                // Every other one is kept, so that the next starts from something else.
                for (step in 0 until STEPS) {
                    if (database.tried(random, step, keep = step % 2 == 0)) saved++
                }
                assertTrue(saved > STEPS / 5, "Only $saved were saved")
            }
        }

    /** Previews one change, and saves it to [keep] it if it can be. */
    private suspend fun LedgerDatabase.tried(
        random: Random,
        step: Int,
        keep: Boolean,
    ): Boolean {
        val preview = somethingToChange(random, step)?.let { previewRequest(it) } ?: return false
        val ready = preview.report.status == RequestStatus.READY
        return ready && keep && preview.confirm().status == RequestStatus.SAVED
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
            0 -> ImportRequest(time = at, edits = listOf(Edit.Merge(account(), account())))
            1 -> ImportRequest(time = at, edits = listOf(Edit.Rename(account(), "Renamed $step")))
            2 -> decided(at, RequestDecision.Void(records.random(random), "typed twice"))
            3 -> merges.randomOrNull(random)?.let { decided(at, RequestDecision.Withdraw(it)) }
            4 -> decided(at, RequestDecision.CorrectAccount(lines.random(random), AnswerAccount.Known(account())))
            5 -> decided(at, RequestDecision.CorrectAccount(lines.random(random), AnswerAccount.New("New $step")))
            6 -> decided(at, RequestDecision.CorrectAsset(lines.random(random), assets.random(random).first))
            7 -> decided(at, RequestDecision.SameEvent(records.random(random), records.random(random), random.nextBoolean()))
            8 -> ImportRequest(time = at, edits = listOf(Edit.Merge(assets.random(random).first, assets.random(random).first)))
            9 -> ImportRequest(time = at, edits = listOf(Edit.NotSame(account(), account())))
            10 -> decided(at, RequestDecision.CorrectDescription(records.random(random), "Said again $step"))
            else -> decided(at, RequestDecision.Happened(records.random(random)))
        }
    }

    private fun decided(
        at: ChangeStamp,
        decision: RequestDecision,
    ) = ImportRequest(time = at, decisions = listOf(decision))

    private companion object {
        const val SEED = 1254
        const val STEPS = 72
        const val KINDS = 12
        val NOW = Instant.parse("2026-12-20T00:00:00Z")
    }
}

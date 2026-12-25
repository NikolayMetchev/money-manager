package com.moneymanager.pages.todo

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.integrityProblems
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.engine.FileBatch
import com.moneymanager.core.engine.ImportRequest
import com.moneymanager.core.engine.applyRequest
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
import com.moneymanager.core.sampledata.SampleSize
import com.moneymanager.core.sampledata.generateSampleData
import com.moneymanager.pages.parts.Outcome
import com.moneymanager.pages.pay.MissingPayRef
import com.moneymanager.pages.pay.PaidWithoutRef
import com.moneymanager.test.core.db.onTestDevice
import com.moneymanager.test.core.db.withTestLedger
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

internal val NOW = Instant.parse("2026-12-20T00:00:00Z")
internal val TODAY = LocalDate(2026, 12, 20)

/** A ledger with To do on it, and statements that are made up line by line. */
abstract class ToDoWorld {
    private var later = 0L

    internal fun time() = Instant.fromEpochMilliseconds(NOW.toEpochMilliseconds() + ++later).onTestDevice()

    internal fun ledger(test: suspend (MoneyManagerDatabase, ToDoPages) -> Unit) =
        runTest {
            withTestLedger { ledger ->
                val database = ledger.database
                test(database, ToDoPages(ledger, { TODAY }) { time() })
                assertEquals(emptyList(), database.integrityProblems())
            }
        }

    internal suspend fun ToDoPages.lines(): List<ToDoLine> = list(emptySet()).groups.flatMap { it.lines }

    internal suspend fun ToDoPages.only(): QuestionPage = assertNotNull(question(lines().single().ref.question))

    internal suspend fun ToDoPages.save(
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

    internal data class Line(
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

    internal fun own(
        account: String,
        amount: String,
        asset: String = "GBP",
    ) = listOf(Line(Standing.Own, account, amount, asset))

    internal fun claimed(
        account: String,
        amount: String,
    ) = listOf(Line(Standing.Claimed, account, amount))

    internal fun gap(name: String) = listOf(Gap(name, GapKind.PART))

    internal fun statement(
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

    internal suspend fun MoneyManagerDatabase.import(vararg files: FileBatch) =
        applyRequest(ImportRequest(files.toList(), time())).requireSaved()
}

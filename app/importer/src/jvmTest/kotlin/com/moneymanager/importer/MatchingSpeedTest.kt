package com.moneymanager.importer

import com.moneymanager.bigdecimal.BigDecimal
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
import com.moneymanager.observationmatcher.match
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.time.Duration.Companion.minutes
import kotlin.time.measureTimedValue

/**
 * The full-pass baseline (E17): a ledger of generated statements, matched in full after each import, with loading, matching
 * and each import timed apart. CI runs a small ledger, so the run stays short. Measure with
 * `--test_env=JAVA_TOOL_OPTIONS=-Dmm.speed.events=50000`: about 70,000
 * records, the size T2 measured (the import engine's design, "Full-pass baseline").
 */
class MatchingSpeedTest {
    @Test
    fun `matching everything after each import on a large ledger`() =
        runTest(timeout = 30.minutes) {
            val events = events(Random(1), EVENTS)
            val files = OWN.flatMap { account -> files(account, events) }
            withInMemoryLedger { database ->
                val [built, initial] =
                    measureTimedValue { database.applyRequest(ImportRequest(files.dropLast(1), TIME)).requireSaved() }
                val [records, load] = measureTimedValue { database.recordsForMatching() }
                val [worked, matching] = measureTimedValue { match(records).map(::conclude) }
                val [unchanged, again] =
                    measureTimedValue { database.applyRequest(ImportRequest(listOf(files.first()), TIME)).requireSaved() }
                val [_, one] = measureTimedValue { database.applyRequest(ImportRequest(listOf(files.last()), TIME)).requireSaved() }
                println(
                    "records=${records.size} transactions=${worked.size} setAside=${worked.count { it.setAside != null }} " +
                        "changed=${built.changed} build=$initial load=$load match=$matching again=$again oneMore=$one",
                )
                assertFalse(unchanged.changed, "Importing a file again changes nothing")
            }
        }

    private data class Event(
        val day: Int,
        val from: String,
        val to: String,
        val pence: Int,
    )

    private fun events(
        random: Random,
        count: Int,
    ): List<Event> =
        List(count) {
            val day = random.nextInt(DAYS)
            val pence = random.nextInt(1, 200_000)
            if (random.nextInt(100) < INTERNAL_PERCENT) {
                val [from, to] = OWN.shuffled(random).take(2)
                Event(day, from, to, pence)
            } else {
                val outsider = "Payee ${random.nextInt(OUTSIDERS)}"
                val own = OWN.random(random)
                if (random.nextBoolean()) Event(day, own, outsider, pence) else Event(day, outsider, own, pence)
            }
        }

    /** One statement of [account] a month. */
    private fun files(
        account: String,
        events: List<Event>,
    ): List<FileBatch> =
        events
            .filter { it.from == account || it.to == account }
            .groupBy { it.day / MONTH }
            .toSortedMap()
            .map { [month, inMonth] ->
                val source = "$account $month"
                val records =
                    inMonth.mapIndexed { index, event ->
                        val amount = BigDecimal(event.pence).movePointLeft(2)
                        val [own, other] = if (event.from == account) (BigDecimal.ZERO - amount) to event.to else amount to event.from
                        ImportRecord(
                            EventTime.DateOnly(START.plus(event.day, DateTimeUnit.DAY)),
                            "Payment ${index + 1}",
                            lines =
                                listOf(
                                    line(Standing.Own, account, own, index + 1),
                                    line(Standing.Claimed, other, BigDecimal.ZERO - own, index + 1),
                                ),
                        )
                    }
                FileBatch(
                    "$source.csv",
                    records.indices.associate { SourceRow(0, it + 1) to listOf(source, "${it + 1}") },
                    ImportBatch(SourceKey(source), producedAt = TIME.time, reading = Reading(source), records = records),
                    source.encodeToByteArray(),
                )
            }

    private fun line(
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

    private companion object {
        val EVENTS = System.getProperty("mm.speed.events")?.toInt() ?: 5_000
        const val DAYS = 730
        const val MONTH = 30
        const val OUTSIDERS = 200
        const val INTERNAL_PERCENT = 40
        val START = LocalDate(2025, 1, 1)
        val OWN = listOf("Current", "Savings", "Card", "Joint")
        val GBP = AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode("GBP"))))
    }
}

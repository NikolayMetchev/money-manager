package com.moneymanager.importer

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.Standing
import com.moneymanager.domain.model.TransactionIdentifier
import com.moneymanager.observationmatcher.Decided
import com.moneymanager.observationmatcher.Line
import com.moneymanager.observationmatcher.Matched
import com.moneymanager.observationmatcher.Movement
import com.moneymanager.observationmatcher.Record
import com.moneymanager.observationmatcher.RecordDecisions
import com.moneymanager.observationmatcher.UNIDENTIFIED
import com.moneymanager.observationmatcher.Word
import com.moneymanager.observationmatcher.matchAll
import com.moneymanager.observationmatcher.plain
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Matching only what a change can reach gives the answer that matching everything gives (import-engine/README.md). */
class ReachTest {
    @Test
    fun `thousands of made-up changes are matched the same by reach as by matching everything`() {
        for (seed in 0 until GENERATED) {
            val random = Random(seed)
            val world = World(random, days = 1 + random.nextInt(40))
            val before = List(random.nextInt(2, 30)) { world.record() }
            var records = before
            var baseline = baselineOf(records, matchAll(records))
            // One change after another, each starting from what reach made of the one before.
            repeat(CHANGES) { step ->
                records = world.changed(records)
                val reached = assertNotNull(matchReached(baseline, records, Int.MAX_VALUE), "seed $seed step $step")
                assertSame(matchAll(records), reached, "seed $seed step $step")
                baseline = baselineOf(records, reached)
            }
        }
    }

    @Test
    fun `an index built before many changes reaches what one built anew reaches`() {
        for (seed in 0 until GENERATED) {
            val random = Random(seed)
            val world = World(random, days = 1 + random.nextInt(40))
            var records = List(random.nextInt(2, 30)) { world.record() }
            val kept = RecordIndex(records)
            var baseline = baselineOf(records, matchAll(records))
            repeat(CHANGES) { step ->
                records = world.changed(records)
                val message = "seed $seed step $step"
                assertEquals(reach(baseline, records, Int.MAX_VALUE, null), reach(baseline, records, Int.MAX_VALUE, kept), message)
                val reached = assertNotNull(matchReached(baseline, records, Int.MAX_VALUE, kept), message)
                assertSame(matchAll(records), reached, message)
                baseline = baselineOf(records, reached)
            }
        }
    }

    @Test
    fun `a change reaches only what it can affect`() {
        val records =
            (1..100L).flatMap { day ->
                listOf(
                    paid("bank", "Current", "Shop", -day, day * 3, id = day * 2),
                    paid("shop", "Shop", "Current", day, day * 3, id = day * 2 + 1),
                )
            }
        val before = baselineOf(records, matchAll(records))
        val corrected = records.map { if (it.id == 20L) it.copy(description = "Corrected") else it }
        assertEquals(setOf(20L, 21L), reach(before, corrected, records.size))
    }

    @Test
    fun `a statement that now covers a day reaches the records of that day`() {
        val bank = listOf(paid("bank", "Current", "Savings", -5, 1, id = 1))
        val savings = paid("savings", "Savings", "Current", 5, 2, id = 2)
        val apart = listOf(savings, paid("other", "Card", "Shop", -9, 1, id = 3))
        val later = paid("bank", "Current", "Shop", -7, 9, id = 4)
        assertReachMatches(bank + apart, bank + apart + later)
        assertReachMatches(bank + apart + later, bank + apart)
    }

    @Test
    fun `lines that add up are reached from any one of them and from what they add up to`() {
        val total = paid("bank", "Current", "Shop", -10, 1, id = 1)
        val parts = listOf(paid("shop", "Shop", "Current", 4, 1, id = 2), paid("shop", "Shop", "Current", 6, 1, id = 3))
        val records = listOf(total) + parts
        assertReachMatches(records, records.map { if (it.id == 3L) it.copy(description = "Six") else it })
        assertReachMatches(records, records.map { if (it.id == 1L) it.copy(description = "Ten") else it })
        assertReachMatches(records, records.filter { it.id != 2L })
        assertReachMatches(records.filter { it.id != 2L }, records)
        val twice = records + paid("shop", "Shop", "Current", 6, 1, id = 4)
        assertReachMatches(records, twice)
        assertReachMatches(twice, records)
    }

    @Test
    fun `a question about two records goes when one of them does`() {
        val sent = paid("bank", "Current", "Savings", -100, 1, id = 1)
        val received = paid("savings", "Savings", "Current", 99, 1, id = 2)
        val both = listOf(sent, received)
        assertTrue(matchAll(both).suggestions.isNotEmpty())
        assertReachMatches(both, listOf(sent))
        assertReachMatches(listOf(sent), both)
    }

    @Test
    fun `a change that reaches most records is left to matching everything`() {
        val records = (1..10L).map { paid("bank", "Current", "Shop", -it, it, id = it) }
        val renamed = records.map { it.copy(description = "Other") }
        assertNull(matchReached(baselineOf(records, matchAll(records)), renamed))
    }

    private fun assertReachMatches(
        before: List<Record>,
        after: List<Record>,
    ) {
        val reached = assertNotNull(matchReached(baselineOf(before, matchAll(before)), after, Int.MAX_VALUE))
        assertSame(matchAll(after), reached)
    }

    private fun paid(
        source: String,
        own: String,
        claim: String,
        amount: Long,
        day: Long,
        id: Long,
    ) = Record(
        SourceKey(source),
        date(day.toInt()),
        "Payment",
        listOf(
            Line(Standing.Own, Movement(own, "GBP", BigDecimal(amount.toString()))),
            Line(Standing.Claimed, Movement(claim, "GBP", BigDecimal((-amount).toString()))),
        ),
        id = id,
    )

    /** Records of a few accounts, sources and amounts, so that they collide in every way that matching looks for. */
    private class World(
        private val random: Random,
        private val days: Int,
    ) {
        private var lastId = 0L
        private var decisions = 0L

        fun record(): Record {
            val id = ++lastId
            val source = SOURCES.random(random)
            val day = random.nextInt(days) + 1
            val instant =
                if (random.nextInt(3) == 0) Instant.parse("${date(day)}T00:00:00Z").plus(random.nextInt(4).seconds) else null
            val own = ACCOUNTS.random(random)
            val asset = if (random.nextInt(4) == 0) "EUR" else "GBP"
            val amount = BigDecimal(listOf(1, 2, 3, 5, 100).random(random).toString()).signed()
            val base =
                Record(
                    SourceKey(source.first),
                    date(day),
                    listOf("Payment", "Fee", "Top up").random(random),
                    emptyList(),
                    id = id,
                    instant = instant,
                    strategy = source.second,
                    institution = if (random.nextBoolean()) "Exchange" else null,
                    identifiers =
                        if (random.nextInt(12) == 0) setOf(TransactionIdentifier("ref", random.nextInt(5).toString())) else emptySet(),
                    window = if (random.nextInt(8) == 0) random.nextInt(4) else null,
                )
            val shape = random.nextInt(20)
            val lines =
                when (shape) {
                    // A trade, which other sources may list in fills.
                    0 -> {
                        listOf(
                            Line(Standing.Own, Movement(own, "GBP", -amount.abs()), exchanged = true),
                            Line(Standing.Own, Movement(own, "BTC", amount.abs()), exchanged = true),
                        )
                    }

                    // Half of an exchange.
                    1 -> {
                        listOf(
                            Line(Standing.Own, Movement(own, asset, amount), exchanged = true),
                            Line(Standing.Claimed, Movement(UNIDENTIFIED, asset, -amount)),
                        )
                    }

                    // An answer a person typed, which only claims.
                    2 -> {
                        listOf(Line(Standing.Claimed, Movement(own, asset, amount)))
                    }

                    else -> {
                        val claim = (ACCOUNTS + UNIDENTIFIED + UNIDENTIFIED - own).random(random)
                        val arrives = if (random.nextInt(10) == 0) amount + BigDecimal("0.01") else amount
                        listOf(
                            Line(Standing.Own, Movement(own, asset, amount)),
                            Line(Standing.Claimed, Movement(claim, asset, -arrives)),
                        )
                    }
                }
            return base.copy(lines = lines)
        }

        private fun BigDecimal.signed() = if (random.nextBoolean()) this else -this

        /** Some records gone, some new, some read differently, and some things said about them. */
        fun changed(records: List<Record>): List<Record> {
            val result = records.toMutableList()
            repeat(random.nextInt(1, 4)) {
                val at = if (result.isEmpty()) -1 else random.nextInt(result.size)
                when (if (at < 0) 0 else random.nextInt(8)) {
                    0 -> {
                        result += record()
                    }

                    1 -> {
                        result.removeAt(at)
                    }

                    2 -> {
                        result[at] = record().copy(id = result[at].id)
                    }

                    3 -> {
                        result[at] = result[at].copy(description = "Renamed")
                    }

                    4 -> {
                        result[at] = result[at].copy(date = date(random.nextInt(days) + 1), instant = null)
                    }

                    5, 6 -> {
                        val other = result.random(random).id
                        if (other != result[at].id) {
                            val said = Decided(random.nextInt(3) > 0, Word(++decisions, decisions))
                            result[at] = result[at].copy(decided = RecordDecisions(sameEvent = mapOf(other to said)))
                        }
                    }

                    // An account is merged into another, or renamed.
                    else -> {
                        val [from, into] = (ACCOUNTS + "Merged").shuffled(random).take(2)
                        for (i in result.indices) {
                            result[i] =
                                result[i].copy(
                                    lines =
                                        result[i].lines.map { line ->
                                            val movement = line.movement
                                            if (movement.account != from) line else line.copy(movement = movement.copy(account = into))
                                        },
                                )
                        }
                    }
                }
            }
            // A record that moved money between two names for one account can't be read.
            return result.filter { record ->
                record.lines.size != 2 || record.trade || record.lines[0].movement.account != record.lines[1].movement.account
            }
        }
    }

    private companion object {
        const val GENERATED = 4_000
        const val CHANGES = 4
        val ACCOUNTS = listOf("Current", "Savings", "Card", "Shop")
        val SOURCES = listOf("bank" to "Bank", "bank 2" to "Bank", "wallet" to "Wallet", "card" to null, "shop" to null)

        fun date(day: Int): String = LocalDate(2026, 1, 1).plus(day - 1, DateTimeUnit.DAY).toString()
    }
}

internal fun assertSame(
    whole: Matched,
    reached: Matched,
    message: String? = null,
) {
    assertEquals(shape(whole), shape(reached), message)
}

/** The events and the questions, whatever order they were found in. */
private fun shape(matched: Matched): Pair<List<String>, List<String>> =
    matched.groups.map { group -> group.map { it.id }.sorted().toString() }.sorted() to
        matched.suggestions
            .map { suggestion -> "${suggestion.kind} ${suggestion.records.map { it.id }} ${suggestion.difference?.plain()}" }
            .distinct()
            .sorted()

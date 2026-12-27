package com.moneymanager.importer

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.reconciliation.ComparedLeg
import com.moneymanager.reconciliation.PairedBy
import com.moneymanager.reconciliation.pairComparison
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class ComparisonPairingTest {
    private val start = Instant.parse("2026-01-01T00:00:00Z")
    private var nextId = 1L

    private fun leg(
        amount: String,
        at: Instant = start,
        agreements: Set<Long> = emptySet(),
        trade: Boolean = false,
    ): ComparedLeg {
        val id = nextId++
        return ComparedLeg(id, id, 1L, 1L, BigDecimal(amount), at, trade, agreements)
    }

    private fun compare(
        theirs: List<ComparedLeg>,
        ours: List<ComparedLeg>,
    ) = pairComparison(theirs, ours, start..(start + 1.days))

    @Test
    fun `one line agrees with those of our legs a moment apart that add up to it`() {
        val line = leg("-10")
        val parts = listOf(leg("-6", start + 1.minutes), leg("-4", start + 2.minutes))
        val other = leg("-5", start + 3.minutes)

        val compared = compare(listOf(line), parts + other)

        val pair = compared.pairs.single()
        assertEquals(PairedBy.AddedUp, pair.by)
        assertEquals(parts.toSet(), pair.ours.toSet())
        assertFalse(pair.agrees)
        assertEquals(listOf(other), compared.onlyOurs)
    }

    @Test
    fun `all of our legs a moment apart can add up to one line`() {
        val parts = listOf(leg("3", start + 1.minutes), leg("7", start + 2.minutes))

        val compared = compare(listOf(leg("10")), parts)

        assertEquals(
            parts.toSet(),
            compared.pairs
                .single()
                .ours
                .toSet(),
        )
    }

    @Test
    fun `legs that add up to something else pair with nothing`() {
        val line = leg("10")
        val parts = listOf(leg("6", start + 1.minutes), leg("3", start + 2.minutes), leg("2", start + 3.minutes))

        val compared = compare(listOf(line), parts)

        assertEquals(emptyList(), compared.pairs)
        assertEquals(listOf(line), compared.onlyTheirs)
    }

    @Test
    fun `decisions that share a movement make one pair`() {
        val theirs = listOf(leg("1", agreements = setOf(7, 8)), leg("2", agreements = setOf(8, 9)))
        val ours = listOf(leg("5", start + 2.hours, agreements = setOf(9)))

        val pair = compare(theirs, ours).pairs.single()

        assertEquals(PairedBy.Person(setOf(7, 8, 9)), pair.by)
        assertEquals(theirs, pair.theirs)
        assertEquals(ours, pair.ours)
        assertTrue(pair.agrees)
    }

    @Test
    fun `the fees of a paired trade add up on each side`() {
        val theirs = listOf(leg("100", trade = true), leg("-0.02"), leg("-0.01"))
        val ours = listOf(leg("100", trade = true), leg("-0.015"), leg("-0.015"))

        val pairs = compare(theirs, ours).pairs

        assertEquals(listOf(PairedBy.SameSecond, PairedBy.TradeFees), pairs.map { it.by })
    }
}

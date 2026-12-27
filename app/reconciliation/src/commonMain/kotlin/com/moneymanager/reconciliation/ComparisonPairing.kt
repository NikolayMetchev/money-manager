package com.moneymanager.reconciliation

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.bigdecimal.BigInteger
import com.moneymanager.observationmatcher.toLedgerUnits
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * One line of a comparison source, or one leg of ours, as comparing sees it (reconciliation.md, "Comparing"). [movement]
 * is what it is part of: their record, or our transaction. Lines of one movement are added up when the other side has
 * them as one.
 */
data class ComparedLeg(
    val id: Long,
    val movement: Long,
    val group: Long,
    val asset: Long,
    val amount: BigDecimal,
    val time: Instant,
    val trade: Boolean,
    /** The decisions saying that this movement agrees with one on the other side. */
    val agreements: Set<Long> = emptySet(),
) {
    internal val units: BigInteger = BigInteger(amount.toLedgerUnits())
}

/** How a pair was found, which says how sure it is. */
sealed interface PairedBy {
    /** A person said that they are the same, whatever they add up to. [decisions] take it back. */
    data class Person(
        val decisions: Set<Long>,
    ) : PairedBy

    /** The same amount at the same second. */
    data object SameSecond : PairedBy

    /** The same amount at another time. */
    data object OtherTime : PairedBy

    /** Several amounts of one side add up to the other. */
    data object AddedUp : PairedBy

    /** Fees of the same trade, added up. */
    data object TradeFees : PairedBy

    /** The same to [places] decimal places, which is all that one side keeps. */
    data class FewerDecimals(
        val places: Int,
    ) : PairedBy
}

/**
 * Their lines and our legs that are one movement. [countedFromTheirs] if ours is only what was counted from their events,
 * which agrees with itself and proves nothing.
 */
data class ComparedPair(
    val theirs: List<ComparedLeg>,
    val ours: List<ComparedLeg>,
    val by: PairedBy,
    val countedFromTheirs: Boolean = false,
) {
    /** If a person said so, or they are one amount each at one second. The rest only probably agree. */
    val agrees: Boolean
        get() = by is PairedBy.Person || (theirs.size == 1 && ours.size == 1 && theirs[0].time.epochSeconds == ours[0].time.epochSeconds)
}

data class Compared(
    val pairs: List<ComparedPair>,
    /** We may lack these. [unknownAssets] are those in an asset that none of our legs of the group has. */
    val onlyTheirs: List<ComparedLeg>,
    val onlyOurs: List<ComparedLeg>,
    val unknownAssets: Set<Long> = emptySet(),
    /** Ours outside the days of their files that nothing was paired with: they aren't missing there. */
    val beyond: List<ComparedLeg> = emptyList(),
)

/** How far apart the two sides of a movement may be: such programs stamp a movement at another point of its life. */
val COMPARING_WINDOW: Duration = 24.hours

/** How far from one of their lines our legs that it adds up may be: the fills of an order, the payouts of a batch. */
val SPLIT_WINDOW: Duration = 15.minutes

/** Below this, the decimals two amounts share say nothing about a movement. */
private const val MIN_SHORTENED_DECIMALS = 4

/** The most search steps spent on one of their lines. */
private const val MAX_SPLIT_STEPS = 200_000

private const val LEDGER_DIGITS = 18

/**
 * Pairs a comparison's lines with our legs, each in its link group, by asset, amount and time. A person's agreements come
 * first, then one leg each at the same second, then the nearest within [window], then the lines of one movement added up,
 * then one line that our legs a moment apart add up to, then the fees of trades already paired, and last what agrees at the
 * decimals both sides keep. Each leg is used once. This is looser than matching on purpose: a wrong pair changes no balance.
 *
 * [theirs] and [ours] hold only what is compared: lines and legs on linked accounts, not void, and not the ends of
 * a transfer within one group. [allOurs] says which assets our accounts have at all. [refused] holds the movements a person
 * said don't agree, as (their movement, our movement).
 */
fun pairComparison(
    theirs: List<ComparedLeg>,
    ours: List<ComparedLeg>,
    range: ClosedRange<Instant>?,
    allOurs: List<ComparedLeg> = ours,
    refused: Set<Pair<Long, Long>> = emptySet(),
    window: Duration = COMPARING_WINDOW,
    splitWindow: Duration = SPLIT_WINDOW,
): Compared {
    val agreed = ours.filter { it.agreements.isNotEmpty() }.mapTo(mutableSetOf()) { it.movement }
    val inScope =
        ours.filter { leg ->
            range != null && (leg.movement in agreed || leg.time in (range.start - window)..(range.endInclusive + window))
        }
    val state = Pairing(refused)

    state.pairAgreed(theirs, inScope)

    val oursByKey = inScope.groupBy { Key(it.group, it.asset, it.units) }

    // The same second, first come first served.
    for (leg in theirs.filter { it !in state.paired }) {
        val best =
            oursByKey[leg.key()]
                ?.firstOrNull { it !in state.used && it.time.epochSeconds == leg.time.epochSeconds && state.allowed(leg, it) }
                ?: continue
        state.pair(listOf(leg), listOf(best), PairedBy.SameSecond)
    }

    // The nearest first, so an early line can't take a later one's closer partner.
    theirs
        .filter { it !in state.paired }
        .groupBy { it.key() }
        .forEach { [key, legs] ->
            val candidates = oursByKey[key]?.filter { it !in state.used } ?: return@forEach
            legs
                .flatMap { leg -> candidates.filter { leg.near(it, window) }.map { Triple(leg, it, leg.distance(it)) } }
                .sortedBy { it.third }
                .forEach { [leg, our, _] ->
                    if (leg !in state.paired && our !in state.used &&
                        state.allowed(leg, our)
                    ) {
                        state.pair(listOf(leg), listOf(our), pairedByAmount(listOf(leg), listOf(our)))
                    }
                }
        }

    // What is left of one movement, added up on each side.
    val ourBundles = bundles(inScope.filter { it !in state.used }) { it.movement }.groupBy { it.key }
    bundles(theirs.filter { it !in state.paired }) { it.movement }
        .flatMap { bundle ->
            ourBundles[bundle.key].orEmpty().filter { (it.time - bundle.time).absoluteValue <= window }.map {
                Triple(bundle, it, (it.time - bundle.time).absoluteValue)
            }
        }.sortedBy { it.third }
        .forEach { [their, our, _] ->
            if (their.legs.none { it in state.paired } && our.legs.none { it in state.used } && state.allowed(their.legs, our.legs)) {
                state.pair(their.legs, our.legs, pairedByAmount(their.legs, our.legs))
            }
        }

    splitLegs(theirs, inScope, state, splitWindow)
    tradeFees(theirs, inScope, state)
    shortened(theirs, inScope, state, window)

    val ourAssets = allOurs.map { it.group to it.asset }.toSet()
    val onlyTheirs = theirs.filter { it !in state.paired }
    return Compared(
        pairs = state.pairs.sortedBy { it.theirs.first().time },
        onlyTheirs = onlyTheirs,
        onlyOurs = inScope.filter { it !in state.used && range != null && it.time in range },
        unknownAssets = onlyTheirs.filter { (it.group to it.asset) !in ourAssets }.mapTo(mutableSetOf()) { it.id },
        beyond = ours.filter { it !in state.used && (range == null || it.time !in range) },
    )
}

private class Pairing(
    val refused: Set<Pair<Long, Long>>,
) {
    val paired = HashSet<ComparedLeg>()
    val used = HashSet<ComparedLeg>()
    val pairs = mutableListOf<ComparedPair>()

    fun allowed(
        their: ComparedLeg,
        our: ComparedLeg,
    ) = (their.movement to our.movement) !in refused

    fun allowed(
        their: List<ComparedLeg>,
        our: List<ComparedLeg>,
    ) = their.all { leg -> our.all { allowed(leg, it) } }

    fun pair(
        their: List<ComparedLeg>,
        our: List<ComparedLeg>,
        by: PairedBy,
    ) {
        paired += their
        used += our
        pairs += ComparedPair(their, our, by)
    }

    /**
     * A person's agreements, each in its own group. Decisions about one movement are one, so all that they name is one pair,
     * whichever side has several.
     */
    fun pairAgreed(
        theirs: List<ComparedLeg>,
        ours: List<ComparedLeg>,
    ) {
        val parent = mutableMapOf<Long, Long>()

        fun find(decision: Long): Long {
            var root = decision
            while (root in parent) root = parent.getValue(root)
            return root
        }
        for (leg in theirs + ours) {
            leg.agreements.zipWithNext().forEach { [first, second] ->
                val one = find(first)
                val other = find(second)
                if (one != other) parent[maxOf(one, other)] = minOf(one, other)
            }
        }

        fun byAgreement(legs: List<ComparedLeg>) =
            legs.filter { it.agreements.isNotEmpty() }.groupBy { it.group to find(it.agreements.first()) }
        val ourSides = byAgreement(ours)
        for ([key, their] in byAgreement(theirs).toList().sortedBy { it.first.second }) {
            val our = ourSides[key] ?: continue
            pair(their, our, PairedBy.Person((their + our).flatMapTo(mutableSetOf()) { it.agreements }))
        }
    }
}

/** How two sides with the same total were paired. */
private fun pairedByAmount(
    theirs: List<ComparedLeg>,
    ours: List<ComparedLeg>,
): PairedBy =
    when {
        theirs.size > 1 || ours.size > 1 -> PairedBy.AddedUp
        theirs[0].time.epochSeconds == ours[0].time.epochSeconds -> PairedBy.SameSecond
        else -> PairedBy.OtherTime
    }

private data class Key(
    val group: Long,
    val asset: Long,
    val units: BigInteger,
)

private fun ComparedLeg.key() = Key(group, asset, units)

private fun ComparedLeg.distance(other: ComparedLeg) = (other.time - time).absoluteValue

private fun ComparedLeg.near(
    other: ComparedLeg,
    window: Duration,
) = distance(other) <= window

private class Bundle(
    val legs: List<ComparedLeg>,
    val key: Key,
) {
    val time: Instant get() = legs.first().time
}

private fun bundles(
    legs: List<ComparedLeg>,
    by: (ComparedLeg) -> Any,
): List<Bundle> =
    legs.groupBy { Triple(it.group, it.asset, by(it)) }.map { [key, bundle] ->
        Bundle(bundle, Key(key.first, key.second, bundle.map { it.units }.reduce { a, b -> a + b }))
    }

private fun BigInteger.sign(): Int = compareTo(BigInteger.ZERO)

/**
 * One of their lines whose legs on our side are several, a moment apart: our leftover legs of its group, asset, direction
 * and kind within [splitWindow] that add up to it exactly. Never the other way round: lines of theirs from unrelated
 * movements are never added up.
 */
private fun splitLegs(
    theirs: List<ComparedLeg>,
    ours: List<ComparedLeg>,
    state: Pairing,
    splitWindow: Duration,
) {
    val pools = ours.filter { it !in state.used }.groupBy { listOf(it.group, it.asset, it.units.sign().toLong(), if (it.trade) 1L else 0L) }
    for (leg in theirs.filter { it !in state.paired && it.units.sign() != 0 }) {
        val parts =
            pools[listOf(leg.group, leg.asset, leg.units.sign().toLong(), if (leg.trade) 1L else 0L)]
                ?.filter { leg.near(it, splitWindow) && it !in state.used && state.allowed(leg, it) }
                ?.takeIf { it.size >= 2 }
                ?.let { findSplit(it, leg.units) }
        if (parts != null) state.pair(listOf(leg), parts, PairedBy.AddedUp)
    }
}

/** The fees of a trade both sides have already paired, added up per second on each side. */
private fun tradeFees(
    theirs: List<ComparedLeg>,
    ours: List<ComparedLeg>,
    state: Pairing,
) {
    val tradeSeconds =
        state.pairs
            .flatMap { it.theirs }
            .filter { it.trade }
            .mapTo(mutableSetOf()) { it.group to it.time.epochSeconds }
    val ourSeconds =
        bundles(ours.filter { it !in state.used && (it.group to it.time.epochSeconds) in tradeSeconds }) { it.time.epochSeconds }
            .associateBy { it.key to it.time.epochSeconds }
    for (bundle in bundles(
        theirs.filter {
            it !in state.paired && (it.group to it.time.epochSeconds) in tradeSeconds
        },
    ) { it.time.epochSeconds }) {
        val our =
            ourSeconds[bundle.key to bundle.time.epochSeconds]
                ?.takeIf { candidate -> candidate.legs.none { it in state.used } && state.allowed(bundle.legs, candidate.legs) }
                ?: continue
        val single = bundle.legs.size == 1 && our.legs.size == 1
        state.pair(bundle.legs, our.legs, if (single) PairedBy.SameSecond else PairedBy.TradeFees)
    }
}

/** What is still left, at the decimals both sides keep of the asset, nearest first: such programs stop short of 18 places. */
private fun shortened(
    theirs: List<ComparedLeg>,
    ours: List<ComparedLeg>,
    state: Pairing,
    window: Duration,
) {
    val theirDecimals = decimalsKept(theirs)
    val ourDecimals = decimalsKept(ours)

    fun places(leg: ComparedLeg): Int? {
        val their = theirDecimals[leg.group to leg.asset] ?: return null
        val our = ourDecimals[leg.group to leg.asset] ?: return null
        return minOf(their, our)
    }

    fun keys(leg: ComparedLeg): List<Key> {
        val kept = places(leg) ?: return emptyList()
        if (kept < MIN_SHORTENED_DECIMALS) return emptyList()
        return leg.units.shortenedTo(kept).map { Key(leg.group, leg.asset, it) }
    }

    val oursByKey =
        ours
            .filter { it !in state.used }
            .flatMap { leg -> keys(leg).map { it to leg } }
            .groupBy({ it.first }, { it.second })
    theirs
        .filter { it !in state.paired }
        .flatMap { leg ->
            keys(leg)
                .flatMap { oursByKey[it].orEmpty() }
                .filter { leg.near(it, window) }
                .map { Triple(leg, it, leg.distance(it)) }
        }.sortedBy { it.third }
        .forEach { [leg, our, _] ->
            if (leg !in state.paired && our !in state.used && state.allowed(leg, our)) {
                state.pair(listOf(leg), listOf(our), PairedBy.FewerDecimals(checkNotNull(places(leg))))
            }
        }
}

/** The most decimal places any leg of each group and asset shows: what that side keeps of the asset. */
private fun decimalsKept(legs: List<ComparedLeg>): Map<Pair<Long, Long>, Int> =
    legs.groupBy { it.group to it.asset }.mapValues { [_, group] -> group.maxOf { it.units.decimalsShown() } }

private fun BigInteger.decimalsShown(): Int {
    val digits = abs().toString()
    return if (sign() == 0) 0 else (LEDGER_DIGITS - (digits.length - digits.trimEnd('0').length)).coerceAtLeast(0)
}

/** The amount at [decimals] places, in units of the last one, both cut and rounded half up. Empty when nothing is left. */
private fun BigInteger.shortenedTo(decimals: Int): Set<BigInteger> {
    val digits = abs().toString()
    val dropped = (LEDGER_DIGITS - decimals).coerceAtLeast(0)
    val cut = BigInteger(digits.dropLast(dropped).ifEmpty { "0" })
    val roundsUp =
        digits
            .takeLast(dropped)
            .padStart(dropped, '0')
            .firstOrNull()
            ?.let { it >= '5' } == true
    val rounded = if (roundsUp) cut + BigInteger(1L) else cut
    return setOf(cut, rounded)
        .filter { it.sign() != 0 }
        .mapTo(mutableSetOf()) { if (sign() < 0) -it else it }
}

/** Two or more of [pool] whose amounts add up to [target], largest first, trying the whole pool first. */
private fun findSplit(
    pool: List<ComparedLeg>,
    target: BigInteger,
): List<ComparedLeg>? {
    val sorted = pool.sortedByDescending { it.units.abs() }
    val amounts = sorted.map { it.units.abs() }
    val goal = target.abs()
    val suffix = ArrayList<BigInteger>(amounts.size + 1)
    var running = BigInteger.ZERO
    for (i in amounts.indices.reversed()) {
        running += amounts[i]
        suffix += running
    }
    suffix.reverse()
    suffix += BigInteger.ZERO
    if (suffix[0] == goal) return sorted
    val chosen = ArrayList<ComparedLeg>()
    var steps = 0

    fun search(
        from: Int,
        remaining: BigInteger,
    ): Boolean {
        if (remaining.sign() == 0) return chosen.size >= 2
        if (from >= amounts.size || steps++ > MAX_SPLIT_STEPS || suffix[from] < remaining) return false
        if (amounts[from] <= remaining) {
            chosen += sorted[from]
            if (search(from + 1, remaining - amounts[from])) return true
            chosen.removeAt(chosen.lastIndex)
        }
        return search(from + 1, remaining)
    }
    return if (search(0, goal)) chosen.toList() else null
}

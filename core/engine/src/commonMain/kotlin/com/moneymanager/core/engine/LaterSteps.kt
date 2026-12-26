package com.moneymanager.core.engine

import com.moneymanager.bigdecimal.BigDecimal
import kotlin.math.abs

private const val FEWEST_PARTS = 2
private const val MOST_PARTS = 4
private const val MOST_CANDIDATES_PER_SOURCE = 12
private const val EXCHANGE_SECONDS = 5L
private const val MILLIS_PER_SECOND = 1000L
private const val CLOSE_PERCENT = 5

/** Sources round, so own lines can add up to a little more than the target and still agree with it. */
private val PART_SLACK = BigDecimal("2")

/** What steps 5 to 7 join, and what they leave for a person. */
internal class LaterSteps(
    val groups: List<List<Record>>,
    val left: List<Record>,
    val suggestions: List<Suggestion>,
)

internal data class Suggestion(
    val kind: SuggestionKind,
    val records: List<Record>,
    val difference: BigDecimal? = null,
)

/** Questions for a person. */
enum class SuggestionKind {
    /** Step 6 found more than one account that fits. */
    ONE_EVENT,

    /** One names the other, and the amounts are close. */
    ONE_EVENT_WITH_FEE,

    /** One names the other, and the amounts are in different assets. */
    TWO_CURRENCIES,

    /** Step 7 found several halves that fit. */
    EXCHANGE_HALVES,

    /** More than one set of lines adds up to it. */
    LINES_ADD_UP,
}

/** Whether a person said that two records are not one event. Such a pair is neither joined nor asked about again. */
internal fun interface Refused {
    fun between(
        first: Record,
        second: Record,
    ): Boolean
}

internal fun laterSteps(
    all: List<Record>,
    unmatched: List<Record>,
    refused: Refused,
): LaterSteps {
    val suggestions = mutableListOf<Suggestion>()
    val [summed, afterSums] = sums(unmatched, suggestions, refused)
    val [alone, afterAlone] = amountAndTimeAlone(all, afterSums, suggestions, refused)
    val [exchanges, left] = exchangeHalves(afterAlone, suggestions, refused)
    suggestions += namedButDifferent(left, refused)
    return LaterSteps(summed + alone + exchanges, left, suggestions)
}

private fun sameAccount(
    first: Movement,
    second: Movement,
): Boolean =
    if (first.accountId != null && second.accountId != null) first.accountId == second.accountId else first.account == second.account

private fun sameAsset(
    first: Movement,
    second: Movement,
): Boolean = if (first.assetId != null && second.assetId != null) first.assetId == second.assetId else first.asset == second.asset

private fun BigDecimal.positive() = this > BigDecimal.ZERO

private fun total(values: List<BigDecimal>) = values.fold(BigDecimal.ZERO) { sum, value -> sum + value }

/** The subsets of [items] of [size], each in the order of [items] and the sets in that order too, leaving out those whose sizes add up past [most]. */
private fun <T> subsetsWithin(
    items: List<T>,
    size: Int,
    most: BigDecimal,
    amount: (T) -> BigDecimal,
): Sequence<List<T>> =
    sequence {
        suspend fun SequenceScope<List<T>>.from(
            start: Int,
            chosen: List<T>,
            sum: BigDecimal,
        ) {
            if (chosen.size == size) {
                yield(chosen)
                return
            }
            for (index in start until items.size) {
                val next = sum + amount(items[index]).abs()
                if (next <= most) from(index + 1, chosen + items[index], next)
            }
        }
        from(0, emptyList(), BigDecimal.ZERO)
    }

/**
 * Step 5: two to four claims, or own lines, of one source add up to another's own line, and no other set does. A refund among
 * the claims counts against the rest. A trade's fills add up in both assets, and when they and the trade name one order, any
 * number of them can. Records of one strategy never add up to each other: it writes an event whole in every file it reads.
 */
private fun sums(
    records: List<Record>,
    suggestions: MutableList<Suggestion>,
    refused: Refused,
): Pair<List<List<Record>>, List<Record>> {
    val used = mutableSetOf<Record>()
    val groups = mutableListOf<List<Record>>()
    // Claims and own lines add up to a target only if they are about its account.
    val neighbours = Neighbours(records) { it.own.movement.accountKeys() + it.claim.landings.flatMap { landing -> landing.accountKeys() } }
    for (target in records) {
        if (target in used) continue
        val own = target.own.movement
        val found = mutableListOf<List<Record>>()
        val others =
            neighbours.of(target, own.accountKeys()).map(records::get).filter {
                it !in used && it != target && it.source != target.source && recordsFitWindow(it, target) &&
                    !refused.between(it, target) && (it.strategy == null || it.strategy != target.strategy)
            }
        for ([_, fromSource] in others.groupBy { it.source }) {
            val claims =
                fromSource
                    .filter {
                        !target.trade && !it.trade &&
                            it.claim.landings.any { claim -> sameAccount(claim, own) && sameAsset(claim, own) } &&
                            (target.claim.movement.account == UNIDENTIFIED || sameAccount(target.claim.movement, it.own.movement))
                    }.take(MOST_CANDIDATES_PER_SOURCE)
            val owns = fromSource.filter { ownFits(it, target) }.take(MOST_CANDIDATES_PER_SOURCE)
            // A claim the other way, a refund of part of it, counts against the rest. Sets whose parts together are well past the
            // target aren.t tried: a refund that large is no part of one payment.
            val most = own.amount.abs() + PART_SLACK
            for (size in FEWEST_PARTS..MOST_PARTS) {
                subsetsWithin(claims, size, most) { it.claim.movement.amount }
                    .filter { parts -> total(parts.map { it.claim.movement.amount }).compareTo(own.amount) == 0 }
                    .forEach(found::add)
                subsetsWithin(owns, size, most) { it.own.movement.amount }
                    .filter { parts -> ownsAddUp(parts, target) }
                    .forEach(found::add)
            }
            found += matchingOrderFills(fromSource, target)
        }
        // Two of the parts that are not one event can't be in one.
        val allowed = found.filter { parts -> parts.none { part -> parts.any { it != part && refused.between(it, part) } } }
        val distinct = allowed.map { it.toSet() }.distinct()
        when {
            distinct.size == 1 -> {
                val parts = allowed.first()
                used += parts + target
                groups += listOf(target) + parts
            }

            distinct.size > 1 -> {
                suggestions += distinct.map { Suggestion(SuggestionKind.LINES_ADD_UP, listOf(target) + it) }
            }
        }
    }
    return groups to records.filter { it !in used }
}

/** An order without a printed id can still match fills that all name an order and happened in the statement's second. */
private fun matchingOrderFills(
    records: List<Record>,
    target: Record,
): List<List<Record>> {
    if (!target.trade) return emptyList()
    val fills =
        records.filter {
            val sameOrder = it.fillOf == target.fillOf
            val sameSecond = target.instant != null && it.instant != null && timeDistance(it, target) < 1_000
            it.fillOf != null && ownFits(it, target) && (sameOrder || (target.fillOf == null && sameSecond))
        }
    return fills.groupBy { it.fillOf }.values.filter { it.size > MOST_PARTS && ownsAddUp(it, target) }
}

/**
 * Its own line is about the target's account and asset, the same way round, and a trade's other side is too. Of a payment,
 * the other side can't be two accounts: what went to savings on three days is no part of a payment to somebody else.
 */
private fun ownFits(
    part: Record,
    target: Record,
): Boolean {
    if (part.trade != target.trade || !sameDirection(part.own.movement, target.own.movement)) return false
    val claims = listOf(part.claim.movement, target.claim.movement)
    return if (target.trade) {
        sameDirection(claims.first(), claims.last())
    } else {
        claims.any { it.account == UNIDENTIFIED } || sameAccount(claims.first(), claims.last())
    }
}

private fun sameDirection(
    first: Movement,
    second: Movement,
): Boolean = sameAccount(first, second) && sameAsset(first, second) && first.amount.positive() == second.amount.positive()

/** Sources round differently, so the sums are compared at the decimals both give: of what was given, and what was received. */
private fun ownsAddUp(
    parts: List<Record>,
    target: Record,
): Boolean =
    agreeAtCommonDecimals(total(parts.map { it.own.movement.amount }), target.own.movement.amount) &&
        (!target.trade || agreeAtCommonDecimals(total(parts.map { it.claim.movement.amount }), target.claim.movement.amount))

/** The account and the asset a line is about. */
private data class StatementKey(
    val accountId: Long?,
    val account: String,
    val asset: Any,
)

/**
 * A claim that says nothing, or names an account of which we have no statement in that asset: a wallet's list of its coins
 * can't say whether pounds reached it. A claim that says whose account it is, a person's, says where the money went even
 * without that person's statement, unless we have one of the account in another asset: then it is ours, whatever a bank
 * calls its holder.
 */
private fun Record.claimIsOpen(statements: Set<StatementKey>): Boolean {
    val key = claim.movement.statementKey()
    return claim.movement.account == UNIDENTIFIED ||
        (key !in statements && (!claim.namesOwner || statements.any { it.accountId == key.accountId && it.account == key.account }))
}

private fun Movement.statementKey() = StatementKey(accountId, if (accountId == null) account else "", assetId ?: asset)

/** What the claim says arrived is what [own] says: a fee may have come off on the way. */
private fun Record.claimSays(own: Movement): Boolean = claim.movement.let { sameAsset(it, own) && it.amount.compareTo(own.amount) == 0 }

private fun aloneFits(
    first: Record,
    second: Record,
    statements: Set<StatementKey>,
): Boolean {
    if (first.trade || second.trade) return false
    if (first.source == second.source || !recordsFitWindow(first, second)) return false
    val own = first.own.movement
    val other = second.own.movement
    if (sameAccount(own, other)) return false
    val opposite = sameAsset(own, other) && (own.amount + other.amount).compareTo(BigDecimal.ZERO) == 0
    if (!opposite && !first.claimSays(other) && !second.claimSays(own)) return false
    // Two records that each name where the money went, and neither the other, are about those accounts, whether or not we
    // have their statements.
    val named = first.claim.movement.account != UNIDENTIFIED && second.claim.movement.account != UNIDENTIFIED
    if (named && !sameAccount(first.claim.movement, other) && !sameAccount(second.claim.movement, own)) return false
    val firstOpen = first.claimIsOpen(statements)
    val secondOpen = second.claimIsOpen(statements)
    return (firstOpen || secondOpen) &&
        (firstOpen || sameAccount(first.claim.movement, other)) &&
        (secondOpen || sameAccount(second.claim.movement, own))
}

/** Step 6: opposite amounts, one saying nothing about the other side, and only one account fits. */
private fun amountAndTimeAlone(
    all: List<Record>,
    records: List<Record>,
    suggestions: MutableList<Suggestion>,
    refused: Refused,
): Pair<List<List<Record>>, List<Record>> {
    val statements = all.map { it.own.movement.statementKey() }.toSet()
    // Only amounts of one size can fit: each one's own, or what it says arrived.
    val sizes = { record: Record ->
        listOf(record.own, record.claim).map { it.movement.amount.sizeKey() }.distinct()
    }
    val neighbours = Neighbours(records, sizes)
    val candidates =
        records.associateWith { record ->
            neighbours
                .of(record, sizes(record))
                .map(records::get)
                .filter { aloneFits(record, it, statements) && !refused.between(record, it) }
        }
    val clear =
        records.filter { record ->
            candidates
                .getValue(record)
                .map { it.own.movement.statementKey() }
                .distinct()
                .size == 1
        }
    records
        .filter { it !in clear }
        .flatMap { record -> candidates.getValue(record).map { other -> listOf(record, other).sortedBy(records::indexOf) } }
        .distinct()
        .forEach { suggestions += Suggestion(SuggestionKind.ONE_EVENT, it) }
    val clearSet = clear.toSet()
    val positions = records.indices.groupBy { records[it] }
    val edges =
        records.indices.filter { records[it] in clearSet }.flatMap { first ->
            candidates
                .getValue(records[first])
                .asSequence()
                .flatMap { positions.getValue(it) }
                .filter { second -> second > first && records[second] in clearSet }
                .distinct()
                .sorted()
                .map { second -> CandidatePair(first, second, timeDistance(records[first], records[second])) }
                .toList()
        }
    val pairs = selectPairs(edges).map { listOf(records[it.first], records[it.second]) }
    val paired = pairs.flatten().toSet()
    return pairs to records.filter { it !in paired }
}

private fun halvesFit(
    first: Record,
    second: Record,
): Boolean {
    if (!first.exchangeHalf || !second.exchangeHalf || first.source == second.source) return false
    val institution = first.institution ?: return false
    if (!institution.equals(second.institution, ignoreCase = true)) return false
    val own = first.own.movement
    val other = second.own.movement
    if (sameAsset(own, other) || own.amount.positive() == other.amount.positive()) return false
    val [a, b] = listOf(first.instant ?: return false, second.instant ?: return false)
    return abs((a - b).inWholeMilliseconds) <= EXCHANGE_SECONDS * MILLIS_PER_SECOND
}

/** Step 7: two halves of one exchange in two files of one institution, seconds apart, and no other half fits. */
private fun exchangeHalves(
    records: List<Record>,
    suggestions: MutableList<Suggestion>,
    refused: Refused,
): Pair<List<List<Record>>, List<Record>> {
    val halves = records.filter { it.exchangeHalf }
    val candidates = halves.associateWith { half -> halves.filter { halvesFit(half, it) && !refused.between(half, it) } }
    val groups = mutableListOf<List<Record>>()
    for (half in halves) {
        val fits = candidates.getValue(half)
        val other = fits.singleOrNull()
        if (other != null && candidates.getValue(other).singleOrNull() == half) {
            if (halves.indexOf(half) < halves.indexOf(other)) groups += listOf(half, other)
        } else {
            for (candidate in fits) {
                if (halves.indexOf(half) < halves.indexOf(candidate)) {
                    suggestions += Suggestion(SuggestionKind.EXCHANGE_HALVES, listOf(half, candidate))
                }
            }
        }
    }
    val joined = groups.flatten().toSet()
    return groups to records.filter { it !in joined }
}

/** Records that name each other but don't add up, which only a person can join. */
private fun namedButDifferent(
    records: List<Record>,
    refused: Refused,
): List<Suggestion> {
    // One names the other only if one's claim is about the other's account.
    val neighbours = Neighbours(records) { it.own.movement.accountKeys() + it.claim.landing.accountKeys() }
    return records.withIndex().flatMap { [index, first] ->
        neighbours
            .of(first, first.own.movement.accountKeys() + first.claim.landing.accountKeys())
            .filter { it > index }
            .map(records::get)
            .filter { first.source != it.source && recordsFitWindow(first, it) && !first.trade && !it.trade }
            .filterNot { refused.between(first, it) }
            .mapNotNull { second ->
                listOf(first to second, second to first)
                    .firstOrNull { [namer, named] -> names(namer, named) }
                    ?.let { [namer, named] -> differenceBetween(namer, named) }
            }
    }
}

/** The namer's claim is about the named record's account, and the named record doesn't name somebody else. */
private fun names(
    namer: Record,
    named: Record,
): Boolean {
    val other = named.claim.movement
    return sameAccount(namer.claim.landing, named.own.movement) &&
        (other.account == UNIDENTIFIED || sameAccount(other, namer.own.movement))
}

private fun differenceBetween(
    namer: Record,
    named: Record,
): Suggestion? {
    val claim = namer.claim.landing
    val own = named.own.movement
    if (!sameAsset(claim, own)) return Suggestion(SuggestionKind.TWO_CURRENCIES, listOf(namer, named))
    if (claim.amount.compareTo(own.amount) == 0 || claim.amount.positive() != own.amount.positive()) return null
    val difference = (claim.amount - own.amount).abs()
    val close = difference * BigDecimal("100") <= own.amount.abs() * BigDecimal(CLOSE_PERCENT.toString())
    return if (close) Suggestion(SuggestionKind.ONE_EVENT_WITH_FEE, listOf(namer, named), difference) else null
}

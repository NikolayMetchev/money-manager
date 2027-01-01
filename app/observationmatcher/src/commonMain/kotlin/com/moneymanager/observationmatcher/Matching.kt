package com.moneymanager.observationmatcher

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.Standing
import kotlinx.datetime.LocalDate
import kotlin.math.abs

const val DEFAULT_WINDOW = 3
private const val MILLIS_PER_DAY = 86_400_000L
private const val SWEEP_TIME_MILLIS = 2_000L
internal const val DAYS_A_WEEK = 7L
private const val THURSDAY = 3L

/** The weekend of a record whose account is nowhere in particular. */
const val SATURDAY_SUNDAY = 0x60
internal const val EVERY_DAY = 0x7f

/** How many ways a pair at one distance in time can be preferred to another: its other sides agree, a person said so. */
private const val PAIR_PREFERENCES = 4
private const val REPEATED_RECORDS_STEP = 2
private const val RECIPROCAL_CLAIMS_STEP = 3
private const val ONE_SIDED_CLAIM_STEP = 4

fun matchingWindow(
    first: Int?,
    second: Int?,
): Int =
    // Asked for every pair that matching tries, so without a list of the two.
    when {
        first == null -> second ?: DEFAULT_WINDOW
        second == null -> first
        else -> maxOf(first, second)
    }

fun businessDaysApart(
    first: LocalDate,
    second: LocalDate,
    limit: Int,
    holidays: Set<LocalDate> = emptySet(),
    weekend: Int = SATURDAY_SUNDAY,
    /** Closed too: kept apart so that no set is made of the two for every pair that matching tries. */
    alsoClosed: Set<LocalDate> = emptySet(),
): Int {
    val from = minOf(first, second).toEpochDays()
    val to = maxOf(first, second).toEpochDays()
    var count = 0
    for (day in from + 1..to) {
        if (!rests(day, weekend) && !closedOn(day, holidays, alsoClosed)) {
            count++
            if (count > limit) break
        }
    }
    return count
}

/**
 * Whether the day is one of a weekend, whose days are bits from Monday. Worked out from the number of the day, whose first was
 * a Thursday, as matching asks too often to build dates.
 */
fun rests(
    epochDay: Long,
    weekend: Int,
): Boolean = weekend and (1 shl (epochDay + THURSDAY).mod(DAYS_A_WEEK).toInt()) != 0

private fun closedOn(
    day: Long,
    holidays: Set<LocalDate>,
    alsoClosed: Set<LocalDate>,
): Boolean {
    if (holidays.isEmpty() && alsoClosed.isEmpty()) return false
    val date = LocalDate.fromEpochDays(day)
    return date in holidays || date in alsoClosed
}

fun weekendOf(isoDays: Collection<Int>): Int = isoDays.fold(0) { bits, day -> bits or (1 shl (day - 1)) }

fun recordsFitWindow(
    first: Record,
    second: Record,
): Boolean {
    if (first.timeRange != null || second.timeRange != null) return first.sharesDate(second)
    val limit = matchingWindow(first.window, second.window)
    // A day is open only if it is at both places.
    val weekend = first.weekend or second.weekend
    return first.days.any { a ->
        second.days.any { b -> businessDaysApart(a, b, limit, first.holidays, weekend, second.holidays) <= limit }
    }
}

data class AccountKey(
    val id: Long?,
    val name: String,
)

private fun Movement.accountKey(): AccountKey = AccountKey(accountId, if (accountId == null) account else "")

data class CoverageKey(
    val source: String,
    val account: AccountKey,
)

data class Coverage(
    val first: String,
    val last: String,
) {
    operator fun contains(date: String): Boolean = date in first..last
}

fun coverage(records: List<Record>): Map<CoverageKey, Coverage> =
    records
        .groupBy {
            CoverageKey(it.source.value, it.own.movement.accountKey())
        }.mapValues { [_, values] -> Coverage(values.minOf { it.date }, values.maxOf { it.date }) }

fun match(records: List<Record>): List<List<Record>> = matchAll(records).groups

class Matched(
    val groups: List<List<Record>>,
    val suggestions: List<Suggestion>,
)

/**
 * Records that speak for an account are matched by the steps. What a person typed as an answer only claims: it joins the
 * event a person said it is part of, else the one whose own line is what it claims, and then a record left on its own whose
 * own line is what it claims joins too.
 *
 * [records] matched, as part of [everything]: what a statement covers and which accounts we have statements of are those of
 * all the records. [onPhase] reports each phase before its work starts.
 * [checkCancellation] lets coroutine callers stop the CPU-bound search.
 */
fun matchAll(
    records: List<Record>,
    everything: List<Record> = records,
    onPhase: (String) -> Unit = {},
    checkCancellation: () -> Unit = {},
): Matched {
    checkCancellation()
    onPhase("Preparing records")
    val [speaking, typed] = records.partition { it.speaks }
    val halves = speaking.flatMap { it.halves() }
    val all = if (everything === records) halves else everything.filter { it.speaks }.flatMap { it.halves() }
    val speakingMatches = matchSpeaking(halves, all, checkCancellation, onPhase)
    onPhase("Joining split records")
    val matched = speakingMatches.joiningHalves(speaking.filter { it.passesThrough })
    if (typed.isEmpty()) return matched
    onPhase("Attaching manually entered records")
    val groups = matched.groups.map { it.toMutableList() }.toMutableList()
    val statements = all.map { it.own.movement.statementKey() }.toSet()
    // A claim can only match an own line of the same size, including amounts changed by a decision.
    val byAmount =
        matched.groups
            .flatten()
            .filter { it.speaks }
            .flatMap { record ->
                record.own.variants
                    .map { it.amount.sizeKey() }
                    .distinct()
                    .map { it to record }
            }.groupBy({ it.first }, { it.second })
    val decidedIds = records.flatMapTo(mutableSetOf()) { it.decided.sameEvent.keys }
    val named = { _: Record -> false }
    val open = { record: Record -> record.payerHasNoStatement(statements) }
    for (answer in typed.sortedBy { it.id }) {
        checkCancellation()
        val possibleClaims by lazy {
            answer.lines
                .flatMap { it.variants.map { movement -> movement.amount.sizeKey() } }
                .distinct()
                .flatMap { byAmount[it].orEmpty() }
                .toSet()
        }
        val namedClaims by lazy { possibleClaims.filterTo(mutableSetOf()) { claimedBy(answer, it, named) } }
        val decidedGroup =
            if (answer.decided.sameEvent.isNotEmpty() || answer.id in decidedIds) {
                groups.firstOrNull { group ->
                    group.any { sameEvent(answer, it) == true } && group.none { sameEvent(answer, it) == false }
                }
            } else {
                null
            }
        val identifierGroup =
            if (decidedGroup == null && answer.identifiers.isNotEmpty()) {
                groups.firstOrNull { group ->
                    group.any { !it.speaks && answer.identifiers.intersect(it.identifiers).isNotEmpty() } &&
                        group.none { sameEvent(answer, it) == false }
                }
            } else {
                null
            }
        // What only says what an amount was made of joins what a person says it is part of, and nothing else.
        val group =
            decidedGroup ?: identifierGroup ?: groups.takeUnless { answer.onlyItemises }?.let { eligibleGroups ->
                claimedGroup(answer, eligibleGroups, namedClaims) {
                    possibleClaims.filterTo(mutableSetOf()) { claimedBy(answer, it, open) }
                }
            }
        if (group == null) {
            groups += mutableListOf(answer)
            continue
        }
        group += answer
        if (!answer.onlyItemises && namedClaims.isNotEmpty()) {
            groups
                .firstOrNull { it.size == 1 && it !== group && it.single() in namedClaims && !refusedBetween(it, group) }
                ?.let { other ->
                    group += other
                    groups.remove(other)
                }
        }
    }
    return Matched(groups, matched.suggestions)
}

/**
 * The one group that has a record the answer claims. Records that name a payer the answer names, or nobody, come first: only
 * if there are none does one whose payer we know nothing of count. Several of either kind leave the answer on its own.
 */
private fun claimedGroup(
    answer: Record,
    groups: List<MutableList<Record>>,
    named: Set<Record>,
    open: () -> Set<Record>,
): MutableList<Record>? {
    fun claimed(records: Set<Record>) =
        if (records.isEmpty()) {
            emptyList()
        } else {
            groups.filter { group -> group.any { it in records } && group.none { sameEvent(answer, it) == false } }
        }
    return claimed(named).ifEmpty { claimed(open()) }.singleOrNull()
}

/**
 * The record speaks for an account, at about the time the answer was given for, and its own line is what the answer claims,
 * or what it claims arrived somewhere nobody knows. A document that itemises what it claims must also agree with the payer the
 * record names, unless [payerIsOpen] says that the name tells nothing.
 */
fun claimedBy(
    answer: Record,
    record: Record,
    payerIsOpen: (Record) -> Boolean,
): Boolean =
    record.speaks && record.source != answer.source && recordsFitWindow(answer, record) &&
        (documentFitsCounterparty(answer, record) || payerIsOpen(record)) &&
        answer.lines.any { claim ->
            claim.landingVariants.any { it in record.own.variants } ||
                (claim.movement.account == UNIDENTIFIED && record.own.variants.any { it.sameAssetAndAmount(claim.movement) })
        }

/**
 * The record names a payer of which there is no statement. A bank often calls an employer by a payment reference, or by a
 * short name that it takes for a person's, so a document doesn't need that name to agree.
 */
fun Record.payerHasNoStatement(statements: Set<StatementKey>): Boolean = claim.movement.statementKey() !in statements

/** An itemised document can supply a bank's unnamed receipt, but must agree with a payer the bank names. */
private fun documentFitsCounterparty(
    document: Record,
    record: Record,
): Boolean {
    if (document.lines.size <= 2) return true
    val other = record.claim.movement
    return other.account == UNIDENTIFIED || document.lines.any { sameAccount(it.movement, other) }
}

private fun Movement.sameAssetAndAmount(other: Movement): Boolean =
    (if (assetId != null && other.assetId != null) assetId == other.assetId else asset == other.asset) &&
        amount.compareTo(other.amount) == 0

/** The order records are taken in, which decides between matches that are as good. */
val MATCHING_ORDER: Comparator<Record> =
    compareByDescending<Record> { it.producedAt }
        .thenBy { it.source.value }
        .thenBy { it.firstRow()?.sheet }
        .thenBy { it.firstRow()?.row }
        .thenBy { it.id }

private fun matchSpeaking(
    records: List<Record>,
    everything: List<Record>,
    checkCancellation: () -> Unit,
    onPhase: (String) -> Unit,
): Matched {
    val ordered = records.sortedWith(MATCHING_ORDER)
    val groups = ordered.indices.associateWith { listOf(it) }.toMutableMap()
    val memberGroup = ordered.indices.toMutableList()

    fun join(
        first: Int,
        second: Int,
    ) {
        val combined = groups.getValue(first) + groups.remove(second).orEmpty()
        groups[first] = combined.sorted()
        combined.forEach { memberGroup[it] = first }
    }

    fun joinUnlessRefused(
        firstMember: Int,
        secondMember: Int,
    ) {
        val first = memberGroup[firstMember]
        val second = memberGroup[secondMember]
        if (first != second && !refusedBetween(groups.getValue(first).map(ordered::get), groups.getValue(second).map(ordered::get))) {
            join(minOf(first, second), maxOf(first, second))
        }
    }
    onPhase("Applying match decisions and identifiers")
    for ([index, other] in decidedPairs(ordered)) {
        if (sameEvent(ordered[index], ordered[other]) == true) joinUnlessRefused(index, other)
    }
    val byIdentifier =
        ordered.indices.flatMap { index -> ordered[index].identifiers.map { it to index } }.groupBy({ it.first }, { it.second })
    for (identified in byIdentifier.values) {
        for (index in identified.drop(1)) joinUnlessRefused(identified.first(), index)
    }
    onPhase("Indexing amounts and statement coverage")
    val byOwn = ordered.indices.flatMap { index -> ordered[index].own.variants.map { it to index } }.groupBy({ it.first }, { it.second })
    // A partial sweep may omit the largest debit, which is the trade's normal own line.
    val byTradeDebit =
        ordered.indices
            .flatMap { index -> ordered[index].tradeDebits().flatMap { it.variants }.map { it to index } }
            .groupBy({ it.first }, { it.second })
    val byClaim =
        ordered.indices.flatMap { index -> ordered[index].claim.landingVariants.map { it to index } }.groupBy({ it.first }, { it.second })
    val copies = copies(ordered)
    val coverage = coverage(everything)
    // Step 2 first joins the records of one strategy: it reads an event the same way in every file, so they are the surest
    // pairs, and three overlapping statements can't then pair them crosswise through another source's copy.
    val passes =
        listOf(
            Triple(REPEATED_RECORDS_STEP, true, "Matching repeated records from the same strategy"),
            Triple(REPEATED_RECORDS_STEP, false, "Matching remaining repeated records"),
            Triple(RECIPROCAL_CLAIMS_STEP, false, "Matching records that name each other"),
            Triple(ONE_SIDED_CLAIM_STEP, false, "Matching records with an unnamed side"),
        )
    for ([step, oneStrategyOnly, phase] in passes) {
        onPhase(phase)
        val possible =
            ordered.indices.flatMap { index ->
                checkCancellation()
                val record = ordered[index]
                val pool =
                    when (step) {
                        REPEATED_RECORDS_STEP -> {
                            record.own.variants.flatMap { byOwn[it].orEmpty() } +
                                record.tradeDebits().flatMap { line -> line.variants.flatMap { byTradeDebit[it].orEmpty() } }
                        }

                        RECIPROCAL_CLAIMS_STEP -> {
                            record.claim.landingVariants.flatMap { byOwn[it].orEmpty() }
                        }

                        else -> {
                            record.claim.landingVariants.flatMap { byOwn[it].orEmpty() } +
                                record.own.variants.flatMap { byClaim[it].orEmpty() }
                        }
                    }
                pool
                    .distinct()
                    .filter {
                        it > index && copies.mayPair(index, it) && (!oneStrategyOnly || oneStrategy(record, ordered[it])) &&
                            matchStep(record, ordered[it], coverage) == step
                    }.map { other ->
                        // Nearer in time first. At the same time, a pair whose other sides agree is preferred, so two statements
                        // listing several payments of one amount pair each payer with itself; then a pair that fits by what a
                        // person said is preferred to one that fits only by what the source said.
                        val decided = matchStep(record, ordered[other], coverage, Line::decidedVariants) == step
                        val agree = sameAccount(record.claim.movement, ordered[other].claim.movement)
                        CandidatePair(
                            index,
                            other,
                            timeDistance(record, ordered[other]) * PAIR_PREFERENCES + (if (agree) 0 else 2) + if (decided) 0 else 1,
                        )
                    }
            }
        val timeAmbiguities =
            possible
                .flatMap { listOf(it.first to it.second, it.second to it.first) }
                .filter { [index, _] -> ordered[index].timeRange != null }
                .groupBy { [index, other] -> index to ordered[other].source }
                .values
                .filter { it.size > 1 }
                .flatten()
                .toSet()
        while (true) {
            val candidates =
                possible
                    .filter { [first, second] -> (first to second) !in timeAmbiguities && (second to first) !in timeAmbiguities }
                    .mapNotNull { edge ->
                        checkCancellation()
                        val first = memberGroup[edge.first]
                        val second = memberGroup[edge.second]
                        if (first == second ||
                            !groupsFit(groups.getValue(first).map(ordered::get), groups.getValue(second).map(ordered::get), coverage)
                        ) {
                            null
                        } else {
                            CandidatePair(minOf(first, second), maxOf(first, second), edge.distance)
                        }
                    }.groupBy { it.first to it.second }
                    .values
                    .map { edges -> edges.minBy { it.distance } }
            val selected = selectPairs(candidates)
            if (selected.isEmpty()) break
            for (edge in selected) join(edge.first, edge.second)
        }
    }
    onPhase("Preparing remaining records")
    return withLaterSteps(everything, groups.values.map { indices -> indices.map(ordered::get) }, checkCancellation, onPhase)
}

/** Steps 6 and 7 for what steps 1 to 5 left alone. */
private fun withLaterSteps(
    everything: List<Record>,
    existing: List<List<Record>>,
    checkCancellation: () -> Unit,
    onPhase: (String) -> Unit,
): Matched {
    // Overlapping exports repeat a payment or a half of an exchange, and a person may have typed its other half: the repeats
    // are one record of it, which the later steps can still pair.
    val repeatable =
        existing
            .filter { group ->
                val half = group.any { it.exchangeHalf } && group.all { it.exchangeHalf || !it.speaks }
                val fill = group.all { it.trade && it.fillOf != null && it.fillOf == group.first().fillOf }
                group.size > 1 && (half || fill || repeats(group))
            }.groupBy { group ->
                val speaking = group.filter { it.speaks }
                // An answer to a To do item can be attached to any copy of the payment.
                speaking.filter { it.claim.accountCorrection != null }.maxByOrNull { checkNotNull(it.claim.accountCorrection).word }
                    ?: speaking.firstOrNull { it.claim.movement.account != UNIDENTIFIED }
                    ?: speaking.first()
            }.filterValues { it.size == 1 }
            .mapValues { it.value.single() }
    val unmatched = existing.filter { it.size == 1 }.flatten() + repeatable.keys
    val whole = { record: Record -> repeatable[record] ?: listOf(record) }
    // A repeated record stands for all its copies: none of them may be of a file, or a strategy, that lists the sum itself.
    val mayAddUp = { part: Record, target: Record ->
        whole(part).all { a -> whole(target).all { b -> a.source != b.source && !oneStrategy(a, b) } }
    }
    val later =
        laterSteps(everything, unmatched, checkCancellation, onPhase, mayAddUp) { first, second ->
            refusedBetween(whole(first), whole(second))
        }
    onPhase("Assembling match results")
    val [kept, refused] = later.groups.partition { !refusedBetween(it, it) }
    val repeatableGroups = repeatable.values.toSet()
    return Matched(
        existing.filter { group -> group.size > 1 && group !in repeatableGroups } + kept.map { group -> group.flatMap(whole) } +
            (later.left + refused.flatten()).map(whole),
        later.suggestions,
    )
}

/** Every record speaks for the same account, and none for the account the money came from or went to. */
private fun repeats(group: List<Record>): Boolean =
    group.none { it.trade } && group.all { it.speaks && sameAccount(it.own.movement, group.first().own.movement) }

fun timeDistance(
    first: Record,
    second: Record,
): Long =
    if (first.timeRange != null || second.timeRange != null) {
        MILLIS_PER_DAY
    } else if (first.instant != null && second.instant != null) {
        abs((first.instant - second.instant).inWholeMilliseconds)
    } else {
        abs(first.days[0].toEpochDays() - second.days[0].toEpochDays()) * MILLIS_PER_DAY
    }

private fun sameAccount(
    first: Movement,
    second: Movement,
): Boolean =
    if (first.accountId != null && second.accountId != null) first.accountId == second.accountId else first.account == second.account

private fun conflictingIdentifiers(
    first: Record,
    second: Record,
): Boolean {
    if (!sameAccount(first.own.movement, second.own.movement)) return false
    val old = first.identifiers.groupBy { it.type }
    val new = second.identifiers.groupBy { it.type }
    return old.keys.intersect(new.keys).any { old.getValue(it).intersect(new.getValue(it).toSet()).isEmpty() }
}

/** A person said that some record of one group is not the same event as some record of the other. */
private fun refusedBetween(
    first: List<Record>,
    second: List<Record>,
): Boolean = first.any { a -> second.any { b -> a != b && sameEvent(a, b) == false } }

private fun groupsFit(
    first: List<Record>,
    second: List<Record>,
    coverage: Map<CoverageKey, Coverage>,
): Boolean =
    !refusedBetween(first, second) &&
        first.all { a ->
            second.all { b ->
                a.source != b.source && !conflictingIdentifiers(a, b) &&
                    (!sameAccount(a.own.movement, b.own.movement) || matchStep(a, b, coverage) == 2)
            }
        }

fun matchStep(
    first: Record,
    second: Record,
    coverage: Map<CoverageKey, Coverage>,
    values: (Line) -> List<Movement> = Line::variants,
): Int? {
    if (first.source == second.source || !recordsFitWindow(first, second) || conflictingIdentifiers(first, second)) return null
    if (sameEvent(first, second) == false) return null
    if ((first.timeRange != null || second.timeRange != null) &&
        !sameAccount(first.own.movement, second.own.movement)
    ) {
        return null
    }
    if (first.trade || second.trade) return if (tradesAgree(first, second, values)) 2 else null
    val own = first.own.movement
    val otherOwn = second.own.movement
    val bothCoverDates =
        coverage[CoverageKey(first.source.value, own.accountKey())]?.contains(second.date) == true &&
            coverage[CoverageKey(second.source.value, otherOwn.accountKey())]?.contains(first.date) == true
    val sameDate = first.sharesDate(second)
    // A strategy reads a record the same way in every file it reads, so its records on two days, or naming two other sides,
    // are two events. Unless it set a window itself: then its dates move, as from when a card was used to when it was charged.
    val datesMove = !oneStrategy(first, second) || (first.window != null && second.window != null)
    val sidesFit = !oneStrategy(first, second) || sameAccount(first.claim.movement, second.claim.movement)
    val datesFit = sidesFit && (sameDate || (datesMove && bothCoverDates))
    if (fits(values(first.own), values(second.own)) && datesFit) return 2
    val firstNamesSecond = fits(landings(first.claim, values), values(second.own))
    val secondNamesFirst = fits(landings(second.claim, values), values(first.own))
    if (firstNamesSecond && secondNamesFirst) return 3
    val firstCompletesSecond = firstNamesSecond && second.claim.movement.account == UNIDENTIFIED
    val secondCompletesFirst = secondNamesFirst && first.claim.movement.account == UNIDENTIFIED
    if (firstCompletesSecond || secondCompletesFirst) return 4
    return null
}

/** Two trades of one account that exchange the same assets. Fees may be split into separate lines by one source. */
private fun tradesAgree(
    first: Record,
    second: Record,
    values: (Line) -> List<Movement>,
): Boolean {
    if (!first.trade || !second.trade || first.dates.none { it in second.dates }) return false
    val a = first.lines.filter { it.standing == Standing.Own }
    val b = second.lines.filter { it.standing == Standing.Own }
    if (a.size == b.size && a.all { line -> b.any { fits(values(line), values(it)) } }) return true
    if (partialSweepOf(first, second, values) || partialSweepOf(second, first, values)) return true
    // A sweep of small balances lists each amount it gave. The receiving amount may have been rounded separately
    // on each of those rows, so compare the sum within one unit of its displayed precision per row.
    if (oneStrategy(first, second) || first.instant == null || second.instant == null) return false
    if (timeDistance(first, second) > SWEEP_TIME_MILLIS) return false
    val aOut = a.filter { it.movement.amount < BigDecimal.ZERO }
    val bOut = b.filter { it.movement.amount < BigDecimal.ZERO }
    val aIn = a.singleOrNull { it.movement.amount > BigDecimal.ZERO } ?: return false
    val bIn = b.singleOrNull { it.movement.amount > BigDecimal.ZERO } ?: return false
    if (aOut.size != bOut.size || aOut.any { line -> bOut.none { fits(values(line), values(it)) } }) return false
    val received = aIn.movement
    val other = bIn.movement
    if (!received.copy(amount = other.amount).sameAmountAs(other)) return false
    val feeOnCredit =
        first.lines.any { it.feeOf?.let(first.lines::getOrNull) === aIn } ||
            second.lines.any { it.feeOf?.let(second.lines::getOrNull) === bIn }
    if (!feeOnCredit) return false
    return sweepCreditsRoundedAlike(received.amount, other.amount, aOut.size)
}

/** How many units of the last digit the figures for one coin of a sweep can be apart. */
private const val SWEEP_ROUNDINGS = 3

/**
 * Whether two figures for what a sweep of [debits] coins received differ by no more than rounding: the credit and its fee
 * can each be rounded at the displayed precision, for each coin, before the amounts are added.
 */
fun sweepCreditsRoundedAlike(
    first: BigDecimal,
    second: BigDecimal,
    debits: Int,
): Boolean {
    val decimals = maxOf(first.decimals(), second.decimals())
    return (first - second).abs() <= BigDecimal((debits * SWEEP_ROUNDINGS).toString()).movePointLeft(decimals)
}

/** A second source can retain only part of a sweep, including the fee on the credit for that portion. */
fun partialSweepOf(
    partial: Record,
    complete: Record,
    values: (Line) -> List<Movement> = Line::variants,
): Boolean {
    if (!partial.trade || !complete.trade || oneStrategy(partial, complete)) return false
    if (partial.instant == null || complete.instant == null || timeDistance(partial, complete) > SWEEP_TIME_MILLIS) return false
    val debits = partial.tradeDebits()
    val allDebits = complete.tradeDebits()
    if (debits.isEmpty() || debits.size >= allDebits.size) return false
    val remaining = allDebits.toMutableList()
    for (line in debits) {
        val match = remaining.indexOfFirst { fits(values(line), values(it)) }
        if (match < 0) return false
        remaining.removeAt(match)
    }
    val credit = partial.lines.singleOrNull { it.standing == Standing.Own && it.movement.amount > BigDecimal.ZERO } ?: return false
    val fullCredit = complete.lines.singleOrNull { it.standing == Standing.Own && it.movement.amount > BigDecimal.ZERO } ?: return false
    if (credit.movement.amount >= fullCredit.movement.amount) return false
    return credit.movement.copy(amount = fullCredit.movement.amount).sameAmountAs(fullCredit.movement) &&
        partial.lines.any { it.feeOf?.let(partial.lines::getOrNull) === credit }
}

fun Record.tradeDebits(): List<Line> =
    if (trade) lines.filter { it.standing == Standing.Own && it.movement.amount < BigDecimal.ZERO } else emptyList()

private fun fits(
    first: List<Movement>,
    second: List<Movement>,
): Boolean = first.any { a -> second.any { b -> a.sameAmountAs(b) } }

private fun landings(
    claim: Line,
    values: (Line) -> List<Movement>,
): List<Movement> = values(claim).flatMap(claim::landingsOf)

const val UNIDENTIFIED = "Unidentified"

private fun Record.firstRow() = lines.flatMap { it.rows }.minWithOrNull(compareBy(SourceRow::sheet, SourceRow::row))

/** Every pair of positions a person said something about, in order. */
private fun decidedPairs(ordered: List<Record>): List<Pair<Int, Int>> {
    val byId = ordered.indices.groupBy { ordered[it].id }
    return ordered.indices
        .flatMap { index ->
            ordered[index]
                .decided.sameEvent.keys
                .flatMap { id -> byId[id].orEmpty() }
                .map { minOf(index, it) to maxOf(index, it) }
        }.filter { [first, second] -> first != second }
        .distinct()
        .sortedWith(compareBy({ it.first }, { it.second }))
}

/** What makes records of one source copies of each other: nothing a match reads tells them apart. */
data class CopyKey(
    val date: String,
    val description: String,
    val lines: List<Movement>,
)

/** Each record's place among the copies its source has of it, and how many copies each source has. */
private class Copies(
    /** What makes records copies of each other, and their sources, as numbers: every pair tried asks about them. */
    private val keys: IntArray,
    private val sources: IntArray,
    private val ranks: IntArray,
    private val counts: Map<Long, Int>,
) {
    /**
     * A record that the other source lists exactly as well pairs only with that, and two statements that each list as many
     * copies pair them in order. Matching pairs as many records as it can first, so otherwise three overlapping statements
     * could pair them crosswise, first with second, second with third and third with first, and no group could take the third.
     * Copies beyond what the other source lists have no such pair, and may be listed there in other words.
     */
    fun mayPair(
        first: Int,
        second: Int,
    ): Boolean {
        val [firstKey, secondKey] = keys[first] to keys[second]
        if (firstKey != secondKey) {
            return ranks[first] > count(sources[second], firstKey) && ranks[second] > count(sources[first], secondKey)
        }
        return count(sources[first], firstKey) != count(sources[second], secondKey) || ranks[first] == ranks[second]
    }

    private fun count(
        source: Int,
        key: Int,
    ): Int = counts[copiesOf(source, key)] ?: 0
}

private fun copiesOf(
    source: Int,
    key: Int,
): Long = (source.toLong() shl Int.SIZE_BITS) or key.toLong()

private fun copies(ordered: List<Record>): Copies {
    val keyIds = mutableMapOf<CopyKey, Int>()
    val sourceIds = mutableMapOf<SourceKey, Int>()
    val keys =
        IntArray(ordered.size) { index ->
            val record = ordered[index]
            val key = CopyKey(record.date, nameKey(record.description), record.lines.map { it.movement })
            keyIds.getOrPut(key) { keyIds.size }
        }
    val sources = IntArray(ordered.size) { index -> sourceIds.getOrPut(ordered[index].source) { sourceIds.size } }
    val seen = mutableMapOf<Long, Int>()
    val ranks =
        IntArray(ordered.size) { index ->
            val copy = copiesOf(sources[index], keys[index])
            (seen.getOrElse(copy) { 0 } + 1).also { seen[copy] = it }
        }
    return Copies(keys, sources, ranks, seen)
}

private fun oneStrategy(
    first: Record,
    second: Record,
): Boolean = first.strategy != null && first.strategy == second.strategy

/** Money that passed through an account was matched as two halves: they are one record again, and their groups one event. */
private fun Matched.joiningHalves(passing: List<Record>): Matched {
    if (passing.isEmpty()) return this
    val whole = passing.flatMap { record -> record.halves().map { it to record } }.toMap()
    val wholeGroups = groups.map { group -> group.map { whole[it] ?: it }.distinct() }
    // A record passing through is in two groups at most, so following them joins every group it is in.
    val groupsOf = mutableMapOf<Record, MutableList<Int>>()
    wholeGroups.forEachIndexed { index, group ->
        for (record in group.filter { it.passesThrough }) groupsOf.getOrPut(record) { mutableListOf() } += index
    }
    val seen = BooleanArray(wholeGroups.size)
    val joined = mutableListOf<List<Record>>()
    for (start in wholeGroups.indices) {
        if (seen[start]) continue
        val pending = ArrayDeque(listOf(start))
        seen[start] = true
        val members = mutableListOf<Record>()
        while (pending.isNotEmpty()) {
            val next = pending.removeFirst()
            for (record in wholeGroups[next]) {
                members += record
                for (other in groupsOf[record].orEmpty().filterNot { seen[it] }) {
                    seen[other] = true
                    pending += other
                }
            }
        }
        joined += members.distinct()
    }
    return Matched(joined, suggestions.map { it.copy(records = it.records.map { record -> whole[record] ?: record }.distinct()) })
}

fun coverageKey(
    record: Record,
    movement: Movement,
): CoverageKey = CoverageKey(record.source.value, movement.accountKey())

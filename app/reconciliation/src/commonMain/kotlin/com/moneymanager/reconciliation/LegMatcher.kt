package com.moneymanager.reconciliation

import com.moneymanager.bigdecimal.BigInteger
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AssetId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.reconciliation.LegTransactionKind
import com.moneymanager.domain.model.reconciliation.ReconciliationLeg
import com.moneymanager.domain.model.reconciliation.ReconciliationLink
import com.moneymanager.tasks.Progress
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * Source legs paired with the real legs recording the same movement: usually one each, but several when
 * the two sides split a movement differently (e.g. the source books a trade and its fee as two legs, the
 * real account one gross leg) — then the legs on each side share a timestamp and sum to the same amount.
 */
data class LegMatch(
    val sourceLegs: List<ReconciliationLeg>,
    val realLegs: List<ReconciliationLeg>,
    /** The "reconciliation-match" relationship a person stored this match as; null when the matcher found it. */
    val matchId: Long? = null,
) {
    constructor(sourceLeg: ReconciliationLeg, realLeg: ReconciliationLeg) : this(listOf(sourceLeg), listOf(realLeg))

    val sourceLeg: ReconciliationLeg get() = sourceLegs.first()
    val realLeg: ReconciliationLeg get() = realLegs.first()

    /** Exact = one leg each at the same second; otherwise found by a later pass. */
    val exact: Boolean
        get() = sourceLegs.size == 1 && realLegs.size == 1 && sourceLeg.timestamp.epochSeconds == realLeg.timestamp.epochSeconds

    /** Settled: a person stored it, or it agrees to the second. Anything else is a near match to accept. */
    val settled: Boolean get() = matchId != null || exact

    val timeDelta: Duration get() = realLeg.timestamp - sourceLeg.timestamp
}

/** A source leg nothing in Money Manager records. */
data class UnmatchedSourceLeg(
    val leg: ReconciliationLeg,
    /** The shadow (wallet) account the leg sits on. */
    val walletAccountId: AccountId,
    /**
     * The leg's asset never occurs on the linked real accounts — typically a spam airdrop the source
     * tracks but nobody would import, so the UI can hide these by default.
     */
    val assetUnknownToMm: Boolean,
)

/** A real leg the source doesn't record. */
data class UnmatchedRealLeg(
    val leg: ReconciliationLeg,
    /** The shadow (wallet) account the real account is linked to. */
    val walletAccountId: AccountId,
)

data class ReconciliationResult(
    /** The span of the source's data; real legs outside it are out of scope. Null when there is none. */
    val sourceRange: ClosedRange<Instant>?,
    val matches: List<LegMatch>,
    /** Source legs to import into Money Manager. */
    val missingInMm: List<UnmatchedSourceLeg>,
    /** Real legs to import into the source. */
    val missingInSource: List<UnmatchedRealLeg>,
    /** Source legs on the linked wallets that a person ignored (see `ReconciliationLeg.isIgnored`). */
    val ignored: List<UnmatchedSourceLeg> = emptyList(),
    /**
     * Every in-scope real leg no match claims, whatever its date: what a source leg may be matched to by hand. Unlike
     * [missingInSource] it isn't limited to the source's date range, so a leg near the range's edge still has its
     * candidates on the other side of it.
     */
    val unclaimedReal: List<UnmatchedRealLeg> = emptyList(),
    /** Each linked wallet's link group (see [linkGroups]); a real leg's [UnmatchedRealLeg.walletAccountId] is its group. */
    val groupOfWallet: Map<AccountId, AccountId> = emptyMap(),
    /** Movements on linkable wallets that lack a comparison account. */
    val unlinkedLegs: List<ReconciliationLeg> = emptyList(),
) {
    /** Whether [a] and [b] are wallets of one link group, so a real leg either can be matched to belongs to both. */
    fun sameGroup(
        a: AccountId,
        b: AccountId,
    ): Boolean = (groupOfWallet[a] ?: a) == (groupOfWallet[b] ?: b)

    /** Stored matches and those that agree to the second. */
    val matched: List<LegMatch> get() = matches.filter { it.settled }

    /** Matches found only by the later passes, for a person to accept. */
    val nearMatches: List<LegMatch> get() = matches.filterNot { it.settled }
}

/** How far apart a fuzzy match may be: sources often stamp a movement at a different point of its life. */
val DEFAULT_FUZZY_WINDOW: Duration = 24.hours

/**
 * How far from a source leg the real legs it was split into may lie: an exchange books each fill of an order, or each
 * payout of a batch, as its own transaction, while the source books one leg for the lot, stamped at one point of it
 * (Koinly's daily Binance commission is the first payout; the rest follow over the next quarter hour).
 */
val DEFAULT_SPLIT_WINDOW: Duration = 15.minutes

/**
 * The fewest decimal places two legs may be compared at. Below this a shared prefix says nothing about a movement, and
 * an asset seen in only a few round legs would seem to be kept that short.
 */
private const val MIN_SHORTENED_DECIMALS = 4

/** The most search steps spent on one source leg; there is no limit on how many legs it may be split into. */
private const val MAX_SPLIT_STEPS = 200_000

/** Named steps of [reconcile], in the order they run, as reported to its progress sink. */
private val STEPS =
    listOf(
        "Applying stored matches",
        "Matching legs at the same second",
        "Matching the nearest legs",
        "Summing the legs of each movement",
        "Summing legs split across transactions",
        "Summing the fees of matched trades",
        "Matching amounts at fewer decimals",
        "Collecting what is left",
    )

/**
 * Matches a reconciliation source's legs against the real legs of the accounts linked to its wallets.
 *
 * A person's stored matches come first: legs whose transactions share a "reconciliation-match" relationship
 * (see [ReconciliationLeg.matchIds]) pair up within a link group whatever their times and amounts. A stored match
 * left with legs on one side only (its partner was deleted) is ignored, so those legs are matched as usual.
 *
 * Legs are compared per **link group** — wallets (shadow accounts) and the real accounts linked to them, joined
 * through shared links (see [linkGroups]) — so a source that books one "Binance" wallet can be compared against
 * several real Binance accounts, and two wallets (Coinbase, Coinbase Pro) against the one account both moved into. A
 * pair matches on (group, asset, signed amount), first at the same second (exact), then nearest within
 * [fuzzyWindow]; each leg is used once, so repeated identical movements pair up one-to-one. A final pass
 * sums the leftover legs of each movement (see [ReconciliationLeg.movementKey]) per group and asset — how
 * a trade or withdrawal whose fee one side books separately and the other folds into the gross amount
 * still reconciles. What is left is then compared at the decimals both sides keep of the asset, so a source that
 * truncates or rounds its amounts still pairs with the full ones (see [decimalsKept] and [shortenedTo]).
 *
 * Out of scope: legs on unlinked shadow accounts (counterparties, fees, wallets still to be linked), real
 * legs outside the source's date range, excluded legs on either side (already-reconciled duplicates,
 * rows the source marks deleted), and
 * transfers internal to one group on either side (e.g. Binance → Binance Earn, which a single-wallet
 * source never sees).
 *
 * @param sourceLegs every leg on the source's shadow accounts
 * @param links the source's shadow→real links
 * @param realLegs every leg on the linked real accounts
 */
fun reconcile(
    sourceLegs: List<ReconciliationLeg>,
    links: List<ReconciliationLink>,
    realLegs: List<ReconciliationLeg>,
    fuzzyWindow: Duration = DEFAULT_FUZZY_WINDOW,
    splitWindow: Duration = DEFAULT_SPLIT_WINDOW,
    onProgress: ((Progress) -> Unit)? = null,
): ReconciliationResult {
    var step = 0

    fun report(inner: Float = 0f) {
        val done = step.coerceAtMost(STEPS.size)
        onProgress?.invoke(
            Progress(
                detail = STEPS[step.coerceAtMost(STEPS.lastIndex)],
                fraction = ((done + inner.coerceIn(0f, 1f)) / STEPS.size).coerceIn(0f, 1f),
                processed = done,
                total = STEPS.size,
            ),
        )
    }

    fun nextStep() {
        step++
        report()
    }
    report()
    // Excluded legs (e.g. rows the source deleted) are out of scope, so they don't widen the range either:
    // a real leg only a deleted row covered mustn't be reported as missing from the source.
    val sourceRange =
        sourceLegs
            .filterNot { it.isExcluded }
            .takeIf { it.isNotEmpty() }
            ?.let { legs -> legs.minOf { it.timestamp }..legs.maxOf { it.timestamp } }
    val groups = linkGroups(links)
    val groupOfWallet = groups.wallets
    val groupOfRealAccount = groups.reals

    fun groupOfSource(accountId: AccountId?): AccountId? = accountId?.let(groupOfWallet::get)

    fun groupOfReal(accountId: AccountId?): AccountId? = accountId?.let(groupOfRealAccount::get)

    fun sourceGroup(id: AccountId) = checkNotNull(groupOfSource(id)) { "Source account is outside the reconciliation group: $id" }

    fun realGroup(id: AccountId) = checkNotNull(groupOfReal(id)) { "Real account is outside the reconciliation group: $id" }

    val inScopeSource = sourceLegs.filter { it.isLinkedExternal(::groupOfSource) }
    val linkedReal = realLegs.filter { it.isLinkedExternal(::groupOfReal) }
    // Stored matches may pair legs any distance apart, so their real legs are in scope wherever they fall.
    val storedRealIds =
        linkedReal
            .filter { it.matchIds.isNotEmpty() }
            .mapTo(mutableSetOf()) { it.transactionId }
    val inScopeReal =
        linkedReal.filter { leg ->
            sourceRange != null &&
                (
                    leg.transactionId in storedRealIds ||
                        // Widened by the window so a source leg near the range's edge can still find its match.
                        leg.timestamp in (sourceRange.start - fuzzyWindow)..(sourceRange.endInclusive + fuzzyWindow)
                )
        }

    val realAssetsByGroup: Map<AccountId, Set<AssetId>> =
        realLegs
            .mapNotNull { leg -> groupOfReal(leg.accountId)?.let { it to leg.amount.asset.id } }
            .groupBy({ it.first }, { it.second })
            .mapValues { it.value.toSet() }

    val realByKey: Map<MatchKey, MutableList<ReconciliationLeg>> =
        inScopeReal.groupByTo(mutableMapOf()) { MatchKey(realGroup(it.accountId), it.amount.asset.id, it.amount.amount) }
    val consumed = HashSet<ReconciliationLeg>()
    val matchedSource = HashSet<ReconciliationLeg>()
    val matches = mutableListOf<LegMatch>()

    fun keyOf(leg: ReconciliationLeg) = MatchKey(sourceGroup(leg.accountId), leg.amount.asset.id, leg.amount.amount)

    // Pass 0: a person's stored matches, per (group, match). A transaction between two linked wallets can be in a
    // match on each, so a leg joins only its own group's.
    val storedSource = inScopeSource.flatMap { leg -> leg.matchIds.map { (sourceGroup(leg.accountId) to it) to leg } }
    val storedReal = inScopeReal.flatMap { leg -> leg.matchIds.map { (realGroup(leg.accountId) to it) to leg } }
    val storedRealByKey = storedReal.groupBy({ it.first }, { it.second })
    storedSource
        .groupBy({ it.first }, { it.second })
        .toList()
        .sortedBy { it.first.second }
        .forEach { [key, sourceSide] ->
            val unmatchedSource = sourceSide.filter { it !in matchedSource }
            val unconsumedReal = storedRealByKey[key].orEmpty().filter { it !in consumed }
            if (unmatchedSource.isEmpty() || unconsumedReal.isEmpty()) return@forEach
            matchedSource += unmatchedSource
            consumed += unconsumedReal
            matches += LegMatch(unmatchedSource, unconsumedReal, matchId = key.second)
        }

    nextStep()
    // Pass 1: the same second, first come first served (the legs are indistinguishable anyway). A leg a stored match
    // already paired is skipped, or a second real record of the same movement would be offered as a match of its own.
    for (leg in inScopeSource.filter { it !in matchedSource }) {
        val best =
            realByKey[keyOf(leg)]
                ?.firstOrNull { it !in consumed && it.timestamp.epochSeconds == leg.timestamp.epochSeconds }
                ?: continue
        consumed += best
        matchedSource += leg
        matches += LegMatch(leg, best)
    }

    nextStep()
    // Pass 2: nearest first across each bucket, so an early leg can't claim a later leg's closer partner.
    inScopeSource
        .filter { it !in matchedSource }
        .groupBy(::keyOf)
        .forEach { [key, legs] ->
            val candidates = realByKey[key]?.filter { it !in consumed } ?: return@forEach
            legs
                .flatMap { leg ->
                    candidates
                        .filter { (it.timestamp - leg.timestamp).absoluteValue <= fuzzyWindow }
                        .map { Triple(leg, it, (it.timestamp - leg.timestamp).absoluteValue) }
                }.sortedBy { it.third }
                .forEach { [leg, real, _] ->
                    if (leg !in matchedSource && real !in consumed) {
                        consumed += real
                        matchedSource += leg
                        matches += LegMatch(leg, real)
                    }
                }
        }

    nextStep()
    // Pass 3: the leftovers of one movement, summed per side (group, asset, movement), nearest first.
    val sourceBundles = bundles(inScopeSource.filter { it !in matchedSource }) { sourceGroup(it.accountId) }
    val realBundles = bundles(inScopeReal.filter { it !in consumed }) { realGroup(it.accountId) }
    val realBundlesByTotal = realBundles.groupBy { it.totalKey }
    val usedRealBundles = HashSet<LegBundle>()
    sourceBundles
        .flatMap { bundle ->
            realBundlesByTotal[bundle.totalKey]
                .orEmpty()
                .filter { (it.timestamp - bundle.timestamp).absoluteValue <= fuzzyWindow }
                .map { Triple(bundle, it, (it.timestamp - bundle.timestamp).absoluteValue) }
        }.sortedBy { it.third }
        .forEach { [sourceBundle, realBundle, _] ->
            if (sourceBundle.legs.none { it in matchedSource } && realBundle !in usedRealBundles) {
                usedRealBundles += realBundle
                consumed += realBundle.legs
                matchedSource += sourceBundle.legs
                matches += LegMatch(sourceBundle.legs, realBundle.legs)
            }
        }

    nextStep()

    matchSplitLegs(
        inScopeSource,
        inScopeReal,
        ::sourceGroup,
        ::realGroup,
        consumed,
        matchedSource,
        matches,
        splitWindow,
        ::report,
    )
    nextStep()

    matchFeesInTradeSeconds(inScopeSource, inScopeReal, ::sourceGroup, ::realGroup, consumed, matchedSource, matches)
    nextStep()
    matchShortenedLegs(inScopeSource, inScopeReal, ::sourceGroup, ::realGroup, consumed, matchedSource, matches, fuzzyWindow)

    step = STEPS.size
    report()

    val ignored =
        sourceLegs
            .filter { leg ->
                val group = groupOfSource(leg.accountId)
                group != null && leg.isIgnored && groupOfSource(leg.counterpartyAccountId) != group
            }.map { UnmatchedSourceLeg(it, it.accountId, assetUnknownToMm = false) }

    return ReconciliationResult(
        sourceRange = sourceRange,
        matches = matches.sortedBy { it.sourceLeg.timestamp },
        missingInMm =
            inScopeSource.filter { it !in matchedSource }.map { leg ->
                val group = sourceGroup(leg.accountId)
                UnmatchedSourceLeg(
                    leg = leg,
                    walletAccountId = leg.accountId,
                    assetUnknownToMm = leg.amount.asset.id !in realAssetsByGroup[group].orEmpty(),
                )
            },
        missingInSource =
            inScopeReal
                .filter { it !in consumed && sourceRange != null && it.timestamp in sourceRange }
                .map { UnmatchedRealLeg(it, realGroup(it.accountId)) },
        ignored = ignored,
        unclaimedReal = linkedReal.filter { it !in consumed }.map { UnmatchedRealLeg(it, realGroup(it.accountId)) },
        groupOfWallet = groupOfWallet,
    )
}

private fun ReconciliationLeg.isLinkedExternal(groupForAccount: (AccountId?) -> AccountId?): Boolean {
    val group = groupForAccount(accountId)
    return group != null && !isExcluded && groupForAccount(counterpartyAccountId) != group
}

private fun matchSplitLegs(
    inScopeSource: List<ReconciliationLeg>,
    inScopeReal: List<ReconciliationLeg>,
    sourceGroup: (AccountId) -> AccountId,
    realGroup: (AccountId) -> AccountId,
    consumed: MutableSet<ReconciliationLeg>,
    matchedSource: MutableSet<ReconciliationLeg>,
    matches: MutableList<LegMatch>,
    splitWindow: Duration,
    onProgress: (Float) -> Unit = {},
) {
    // Pass 4: one source leg whose real side is several transactions a moment apart (an order's fills, a batch of
    // dust conversions): leftover real legs, however many, of its group, asset, direction and kind within
    // [splitWindow] that sum to it exactly. Only this direction: several source legs summing to one real leg is
    // what pass 3 allows within a movement, and unrelated source legs must never be summed (see the tests).
    val splitRealByKey =
        inScopeReal
            .filter { it !in consumed }
            .groupBy { SplitKey(realGroup(it.accountId), it.amount.asset.id, it.amount.amount.sign(), it.kind) }
    val splitSources = inScopeSource.filter { it !in matchedSource && it.amount.amount.sign() != 0 }
    splitSources.forEachIndexed { index, leg ->
        if (index % PROGRESS_EVERY == 0) onProgress(index.toFloat() / splitSources.size)
        val pool =
            splitRealByKey[SplitKey(sourceGroup(leg.accountId), leg.amount.asset.id, leg.amount.amount.sign(), leg.kind)]
                ?.filter { (it.timestamp - leg.timestamp).absoluteValue <= splitWindow && it !in consumed }
                ?: return@forEachIndexed
        val parts = pool.takeIf { it.size >= 2 }?.let { findSplit(it, leg.amount.amount) } ?: return@forEachIndexed
        consumed += parts
        matchedSource += leg
        matches += LegMatch(listOf(leg), parts)
    }
}

private fun matchFeesInTradeSeconds(
    inScopeSource: List<ReconciliationLeg>,
    inScopeReal: List<ReconciliationLeg>,
    sourceGroup: (AccountId) -> AccountId,
    realGroup: (AccountId) -> AccountId,
    consumed: MutableSet<ReconciliationLeg>,
    matchedSource: MutableSet<ReconciliationLeg>,
    matches: MutableList<LegMatch>,
) {
    // Pass 5: the fees of a trade both sides already matched, summed per side (group, asset, second). A
    // source can book one fee for an order whose every fill the exchange charged separately (Koinly's
    // single trade fee against Bybit's per-fill tradingFee rows): separate transactions, so pass 3 never
    // bundles them. Only seconds holding a matched trade qualify — two unrelated rewards that happen to
    // share a second are still never summed.
    val matchedTradeSeconds =
        matches
            .flatMap { it.sourceLegs }
            .filter { it.kind == LegTransactionKind.TRADE }
            .mapTo(mutableSetOf()) { sourceGroup(it.accountId) to it.timestamp.epochSeconds }

    fun inMatchedTradeSecond(
        leg: ReconciliationLeg,
        group: AccountId,
    ) = (group to leg.timestamp.epochSeconds) in matchedTradeSeconds

    val sourceBySecond =
        secondBundles(
            inScopeSource.filter { it !in matchedSource && inMatchedTradeSecond(it, sourceGroup(it.accountId)) },
        ) { sourceGroup(it.accountId) }
    val realBySecond =
        secondBundles(
            inScopeReal.filter { it !in consumed && inMatchedTradeSecond(it, realGroup(it.accountId)) },
        ) { realGroup(it.accountId) }
            .associateBy { it.totalKey to it.timestamp.epochSeconds }
    for (bundle in sourceBySecond) {
        val real =
            realBySecond[bundle.totalKey to bundle.timestamp.epochSeconds]
                ?.takeIf { candidate -> candidate.legs.none { it in consumed } }
                ?: continue
        consumed += real.legs
        matchedSource += bundle.legs
        matches += LegMatch(bundle.legs, real.legs)
    }
}

private fun matchShortenedLegs(
    inScopeSource: List<ReconciliationLeg>,
    inScopeReal: List<ReconciliationLeg>,
    sourceGroup: (AccountId) -> AccountId,
    realGroup: (AccountId) -> AccountId,
    consumed: MutableSet<ReconciliationLeg>,
    matchedSource: MutableSet<ReconciliationLeg>,
    matches: MutableList<LegMatch>,
    fuzzyWindow: Duration,
) {
    // Pass 6: what no exact pass could pair, compared at the decimals both sides keep of that asset, nearest first.
    // Koinly and Accointing stop short of the 18 places a real leg can hold, so they never equal it exactly.
    val sourceDecimals = decimalsKept(inScopeSource) { sourceGroup(it.accountId) }
    val realDecimals = decimalsKept(inScopeReal) { realGroup(it.accountId) }

    fun shortenedKeys(
        group: AccountId,
        amount: Money,
    ): List<ShortenedKey> {
        val keptBySource = sourceDecimals[group to amount.asset.id] ?: return emptyList()
        val keptByReal = realDecimals[group to amount.asset.id] ?: return emptyList()
        val decimals = minOf(keptBySource, keptByReal).takeIf { it >= MIN_SHORTENED_DECIMALS } ?: return emptyList()
        return amount.shortenedTo(decimals).map { ShortenedKey(group, amount.asset.id, it) }
    }

    val realByShortened =
        inScopeReal
            .filter { it !in consumed }
            .flatMap { leg -> shortenedKeys(realGroup(leg.accountId), leg.amount).map { it to leg } }
            .groupBy({ it.first }, { it.second })
    inScopeSource
        .filter { it !in matchedSource }
        .flatMap { leg ->
            shortenedKeys(sourceGroup(leg.accountId), leg.amount)
                .flatMap { realByShortened[it].orEmpty() }
                .filter { (it.timestamp - leg.timestamp).absoluteValue <= fuzzyWindow }
                .map { Triple(leg, it, (it.timestamp - leg.timestamp).absoluteValue) }
        }.sortedBy { it.third }
        .forEach { [leg, real, _] ->
            if (leg !in matchedSource && real !in consumed) {
                consumed += real
                matchedSource += leg
                matches += LegMatch(leg, real)
            }
        }
}

/** The legs of one side of one movement (see [ReconciliationLeg.movementKey]) in one group and asset. */
private data class LegBundle(
    val legs: List<ReconciliationLeg>,
    val totalKey: MatchKey,
) {
    val timestamp: Instant get() = legs.first().timestamp
}

private fun bundles(
    legs: List<ReconciliationLeg>,
    groupOf: (ReconciliationLeg) -> AccountId,
): List<LegBundle> =
    legs
        .groupBy { Triple(groupOf(it), it.amount.asset.id, it.movementKey) }
        .map { [key, bundleLegs] ->
            LegBundle(bundleLegs, MatchKey(key.first, key.second, bundleLegs.map { it.amount.amount }.reduce { a, b -> a + b }))
        }

private fun secondBundles(
    legs: List<ReconciliationLeg>,
    groupOf: (ReconciliationLeg) -> AccountId,
): List<LegBundle> =
    legs
        .groupBy { Triple(groupOf(it), it.amount.asset.id, it.timestamp.epochSeconds) }
        .map { [key, bundleLegs] ->
            LegBundle(bundleLegs, MatchKey(key.first, key.second, bundleLegs.map { it.amount.amount }.reduce { a, b -> a + b }))
        }

/** Real legs that can be parts of one source leg: same group, asset, direction and kind. */
private data class SplitKey(
    val group: AccountId,
    val assetId: AssetId,
    val sign: Int,
    val kind: LegTransactionKind,
)

private const val PROGRESS_EVERY = 200

private fun BigInteger.sign(): Int = compareTo(BigInteger.ZERO)

/**
 * Some subset of [pool] (two legs or more) whose amounts sum to [target], if any. Every leg has the target's sign,
 * so the search runs largest first and prunes a branch as soon as a leg overshoots what remains or what is left can
 * no longer reach it. The whole pool is tried first, as the source usually folds everything in the window into one
 * leg. The number of legs is unbounded; only [MAX_SPLIT_STEPS] bounds the work, so a pathological pool can't hang
 * the screen: past it the leg is left for a person to match.
 */
private fun findSplit(
    pool: List<ReconciliationLeg>,
    target: BigInteger,
): List<ReconciliationLeg>? {
    val sorted = pool.sortedByDescending { it.amount.amount.abs() }
    val amounts = sorted.map { it.amount.amount.abs() }
    val goal = target.abs()
    // suffix[i] = what legs i.. add up to, the most they could contribute.
    val suffix = ArrayList<BigInteger>(amounts.size + 1)
    var running = BigInteger.ZERO
    for (i in amounts.indices.reversed()) {
        running += amounts[i]
        suffix += running
    }
    suffix.reverse()
    suffix += BigInteger.ZERO
    if (suffix[0] == goal) return sorted
    val chosen = ArrayList<ReconciliationLeg>()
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

private data class ShortenedKey(
    val group: AccountId,
    val assetId: AssetId,
    val signedAmount: BigInteger,
)

/**
 * The most decimal places any leg of each group and asset shows: what that side keeps of the asset, rather than what
 * one leg happens to need. A source writing six places means 0.5 as 0.500000, which must not match a real 0.532 at one
 * place. It is per asset because one source keeps different assets differently.
 */
private fun decimalsKept(
    legs: List<ReconciliationLeg>,
    groupOf: (ReconciliationLeg) -> AccountId,
): Map<Pair<AccountId, AssetId>, Int> =
    legs
        .groupBy { groupOf(it) to it.amount.asset.id }
        .mapValues { [_, groupLegs] -> groupLegs.maxOf { it.amount.decimalsShown() } }

/** Stored amounts are in units of one over the asset's scale factor, a power of ten, so decimal places are digits to count. */
private fun Money.scaleDigits(): Int = asset.scaleFactor.toString().length - 1

private fun Money.decimalsShown(): Int {
    val digits = amount.abs().toString()
    return if (amount.sign() == 0) 0 else (scaleDigits() - (digits.length - digits.trimEnd('0').length)).coerceAtLeast(0)
}

/**
 * The signed amount at [decimals] places, in units of the last one: both cut and rounded half up, as a source may do
 * either. Empty when nothing is left of it.
 */
private fun Money.shortenedTo(decimals: Int): Set<BigInteger> {
    val digits = amount.abs().toString()
    val dropped = (scaleDigits() - decimals).coerceAtLeast(0)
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
        .mapTo(mutableSetOf()) { if (amount.sign() < 0) -it else it }
}

private data class MatchKey(
    val group: AccountId,
    val assetId: AssetId,
    val signedAmount: BigInteger,
)

/** Each wallet's and each real account's link group, named by the group's lowest wallet id (see [linkGroups]). */
internal class LinkGroups(
    val wallets: Map<AccountId, AccountId>,
    val reals: Map<AccountId, AccountId>,
)

/**
 * The link groups of one source's [links]: wallets and real accounts joined by links, directly or through each other.
 * A real account may mirror several wallets (Coinbase and Coinbase Pro both moved into one Coinbase account), so its
 * legs are compared against all of their legs, and a transfer between those wallets is internal to the group.
 */
internal fun linkGroups(links: List<ReconciliationLink>): LinkGroups {
    val parent = mutableMapOf<AccountId, AccountId>()

    fun find(wallet: AccountId): AccountId {
        var root = wallet
        while (parent.getValue(root) != root) root = parent.getValue(root)
        return root
    }
    links.forEach { if (it.shadowAccountId !in parent) parent[it.shadowAccountId] = it.shadowAccountId }

    // Every root is its set's lowest wallet id, so a group's name doesn't depend on the order of the links.
    fun union(
        a: AccountId,
        b: AccountId,
    ) {
        val [low, high] = listOf(find(a), find(b)).sortedBy { it.id }
        parent[high] = low
    }
    links.groupBy({ it.realAccountId }, { it.shadowAccountId }).values.forEach { wallets ->
        wallets.zipWithNext().forEach { [a, b] -> union(a, b) }
    }
    val wallets = parent.keys.associateWith(::find)
    val reals = links.associate { it.realAccountId to wallets.getValue(it.shadowAccountId) }
    return LinkGroups(wallets, reals)
}

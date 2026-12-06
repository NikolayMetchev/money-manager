package com.moneymanager.observationmatcher

import com.moneymanager.bigdecimal.BigInteger
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.TransactionId
import com.moneymanager.domain.model.observation.ObservationId
import com.moneymanager.domain.model.observation.ObservationPin
import com.moneymanager.domain.model.observation.ObservedAssetId
import com.moneymanager.domain.model.observation.ObservedValues
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * The stored observations a [ScopeClosure] reads, by the narrow keys a database answers from its indexes. Every read
 * returns ids; [load] turns them into observations.
 */
interface ObservationStore {
    /**
     * The observations among [ids] that take part in matching (none a re-run reserved), each with every other such
     * observation of its owner: a record's legs and fee are only ever matched together.
     */
    suspend fun load(ids: Set<ObservationId>): List<MatchObservation>

    /** Every observation on one of [transactions]. */
    suspend fun onTransactions(transactions: Set<TransactionId>): Set<ObservationId>

    /** The transactions a stored `reconciled` link made by the matcher joins to one of [transactions]. */
    suspend fun linkedTransactions(transactions: Set<TransactionId>): Set<TransactionId>

    /** Transfers of [asset] moving exactly [amount], at a time within [range]. */
    suspend fun sameAssetAmount(
        asset: ObservedAssetId,
        amount: BigInteger,
        range: ClosedRange<Instant>,
    ): Set<ObservationId>

    /** Transfers of [asset] into or out of [account], at a time within [range]. */
    suspend fun touching(
        account: AccountId,
        asset: ObservedAssetId,
        range: ClosedRange<Instant>,
    ): Set<ObservationId>

    /**
     * Own movements (`main` legs) of records that charge a fee, of [asset] into or out of [account], at a time within
     * [range]: the net legs a gross/itemised match compares a single leg with.
     */
    suspend fun feeChargersTouching(
        account: AccountId,
        asset: ObservedAssetId,
        range: ClosedRange<Instant>,
    ): Set<ObservationId>

    /** Trades between the same accounts and assets as [trade], whatever their amounts and times. */
    suspend fun tradesLike(trade: ObservedValues.Trade): Set<ObservationId>

    /**
     * The longest an approximately-dated transfer's span runs past its own time (zero with none): a record whose time
     * falls before a range can still reach into it, and the reads by time start that much earlier.
     */
    suspend fun longestApproximateSpan(): Duration

    /** Observations that report the id [observation]'s source identifies it by (its API id or unique key), in its family. */
    suspend fun sameIdentity(observation: MatchObservation): Set<ObservationId>
}

/**
 * The observations a write could affect (#1712): the closure of the changed ones under every relation the match reads,
 * followed until it stops growing. Matching the closure alone gives the whole-database match's answer for every
 * observation in it, and leaves everything else as it is, because each decision the match makes looks only at the
 * groups of the observations it relates:
 *
 * - a candidate pair of any [PairRule] (same bucket, overlapping bounds, a distance), and a [MatchStage]'s shared key;
 * - a shape match the [ShapeMatcher] could make, every potential one (a split conduit looks at every chain movement in
 *   its window, not only the nearest few);
 * - sharing a transaction (which group keeps it), an owner (a record's legs and fee), a pin's transaction, or a stored
 *   `reconciled` link (which the sync keeps or deletes by comparing it with the match).
 *
 * Decisions cascade along these (whether B pairs with A decides whether C is free), so the closure is followed to the
 * end rather than cut at a time window. Neighbours are read by key ([ObservationStore]) and kept only when they really
 * relate to an observation already in, so a busy account's history isn't dragged in by one record.
 *
 * Returns null when the closure grows past [limit] observations: the caller matches everything instead.
 */
class ScopeClosure(
    private val matcher: ObservationMatcher,
    private val shapeMatcher: ShapeMatcher,
    private val store: ObservationStore,
    private val families: Collection<String>,
    private val limit: Int,
) {
    init {
        // The neighbour reads below cover the trade aggregation stage (a trade's pair); another stage would need its own.
        require(matcher.stageReasons.all { it == ShapeReason.TRADE_AGGREGATION }) { "no closure reads for stages ${matcher.stageReasons}" }
    }

    suspend fun of(
        seeds: Set<ObservationId>,
        pins: Collection<ObservationPin> = emptyList(),
    ): List<MatchObservation>? {
        val pinnedTo = pins.groupBy({ it.transactionId }, { it.observationId })
        val pinOf = pins.associate { it.observationId to it.transactionId }
        val inScope = linkedMapOf<ObservationRef, MatchObservation>()
        val cache = mutableMapOf<ObservationId, MatchObservation>()

        suspend fun loaded(ids: Set<ObservationId>): List<MatchObservation> {
            val missing = ids.filterTo(mutableSetOf()) { it !in cache }
            if (missing.isNotEmpty()) {
                store.load(missing).forEach { o -> o.storedId?.let { cache[it] = o } }
            }
            // A load brings whole owners: whatever came with an id is its owner's, and belongs with it.
            val owners = ids.mapNotNullTo(mutableSetOf()) { cache[it]?.ref?.owner }
            return cache.values.filter { it.ref.owner in owners }
        }

        fun admit(observations: Collection<MatchObservation>): List<MatchObservation> =
            observations.filter { o -> (o.ref !in inScope).also { if (it) inScope[o.ref] = o } }

        val span = store.longestApproximateSpan()
        var frontier = admit(loaded(seeds))
        while (frontier.isNotEmpty()) {
            if (inScope.size > limit) return null
            val transactions =
                frontier.flatMapTo(mutableSetOf()) { o -> listOfNotNull(o.current, o.storedId?.let(pinOf::get)) }
            val linked = transactions + store.linkedTransactions(transactions)
            val unconditional =
                store.onTransactions(linked) + linked.flatMap { pinnedTo[it].orEmpty() }

            val byOwner = inScope.values.groupBy { it.ref.owner }
            val candidatesOf = frontier.associateWith { neighbourIds(it, byOwner.getValue(it.ref.owner), span) }
            val pool = loaded(unconditional + candidatesOf.values.flatten())
            val byId = pool.mapNotNull { o -> o.storedId?.let { it to o } }.toMap()

            val next = mutableListOf<MatchObservation>()
            next += admit(unconditional.mapNotNull(byId::get))
            candidatesOf.forEach { [observation, ids] ->
                next += admit(ids.mapNotNull(byId::get).filter { matcher.related(observation, it) })
            }
            // A shape match needs whole owners on both sides (a chain's legs, a record's fee), which the pool holds.
            val frontierRefs = frontier.mapTo(mutableSetOf()) { it.ref }
            shapeMatcher
                .potentialLinks((frontier + pool).distinctBy { it.ref })
                .filter { members -> members.any { it in frontierRefs } }
                .forEach { members -> next += admit(pool.filter { it.ref in members }) }
            // Every observation admitted brings its owner whole.
            val owners = next.mapTo(mutableSetOf()) { it.ref.owner }
            next += admit(pool.filter { it.ref.owner in owners })
            frontier = next
        }
        return inScope.values.toList()
    }

    /**
     * Every stored observation that might relate to [observation] ([owner] is its owner's observations): a superset,
     * filtered by the real relations.
     */
    private suspend fun neighbourIds(
        observation: MatchObservation,
        owner: List<MatchObservation>,
        span: Duration,
    ): Set<ObservationId> =
        buildSet {
            addAll(store.sameIdentity(observation))
            when (val values = observation.content.values) {
                is ObservedValues.Trade -> {
                    addAll(store.tradesLike(values))
                }

                is ObservedValues.Transfer -> {
                    val range = reach(observation, span)
                    addAll(store.sameAssetAmount(values.assetId, values.amount, range))
                    shapeMatcher.grossAmountOf(observation, owner)?.let { addAll(store.sameAssetAmount(values.assetId, it, range)) }
                    shapeMatcher.conduitsOf(observation, owner).forEach { addAll(store.touching(it, values.assetId, range)) }
                    matcher.partnerAccounts(observation).forEach { addAll(store.touching(it, values.assetId, range)) }
                    if (shapeMatcher.couldBeGross(observation, owner)) {
                        // A gross leg against another record's net leg and fee: amounts differ by the fee, so read the account.
                        addAll(store.feeChargersTouching(values.sourceAccountId, values.assetId, range))
                        addAll(store.feeChargersTouching(values.targetAccountId, values.assetId, range))
                    }
                }
            }
        }

    /** Every instant a record any rule or shape match pairs [observation] with could carry. */
    private fun reach(
        observation: MatchObservation,
        span: Duration,
    ): ClosedRange<Instant> {
        val start = observation.content.values.timestamp()
        val end = maxOf(start, observation.crossSource.approximateUntil ?: start)
        val ranges = matcher.partnerReach(observation) + families.map { shapeMatcher.candidateBounds(observation, it) ?: UNBOUNDED }
        val from = minOf(start, ranges.minOfOrNull { it.start } ?: start)
        // A partner dated before the range can still reach into it with its own approximate span.
        val earliest = if (from == Instant.DISTANT_PAST) from else from - span
        return earliest..maxOf(end, ranges.maxOfOrNull { it.endInclusive } ?: end)
    }
}

/** All time: what a rule or window that can't bound its partners reaches. */
internal val UNBOUNDED: ClosedRange<Instant> = Instant.DISTANT_PAST..Instant.DISTANT_FUTURE

package com.moneymanager.importer

import com.moneymanager.bigdecimal.BigInteger
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.SourceType
import com.moneymanager.domain.model.TransactionId
import com.moneymanager.domain.model.WellKnownIds
import com.moneymanager.domain.model.observation.ObservationId
import com.moneymanager.domain.model.observation.ObservedAssetId
import com.moneymanager.domain.model.observation.ObservedValues
import com.moneymanager.domain.repository.MatchScopeReadRepository
import com.moneymanager.domain.repository.ObservationReadRepository
import com.moneymanager.domain.repository.RelationshipReadRepository
import com.moneymanager.importengineapi.MatchFamily
import com.moneymanager.observationmatcher.MatchObservation
import com.moneymanager.observationmatcher.ObservationStore
import kotlin.time.Duration
import kotlin.time.Instant

/** What a [com.moneymanager.observationmatcher.ScopeClosure] reads (#1712), from the database's indexes. */
internal class MatchClosureStore(
    private val observations: ObservationReadRepository,
    private val matchScope: MatchScopeReadRepository,
    private val relationships: RelationshipReadRepository?,
    private val loader: MatchScopeLoader,
    private val families: Map<String, MatchFamily>,
) : ObservationStore {
    override suspend fun load(ids: Set<ObservationId>): List<MatchObservation> {
        if (ids.isEmpty()) return emptyList()
        val owners = observations.getUnreservedObservations(ids).mapTo(mutableSetOf()) { it.owner }
        val whole = observations.getUnreservedObservations(observations.getObservationIdsOfOwners(owners))
        return loader.toMatch(whole, families)
    }

    override suspend fun onTransactions(transactions: Set<TransactionId>): Set<ObservationId> =
        if (transactions.isEmpty()) emptySet() else matchScope.getObservationIdsOfTransactions(transactions)

    override suspend fun linkedTransactions(transactions: Set<TransactionId>): Set<TransactionId> {
        val repository = relationships ?: return emptySet()
        if (transactions.isEmpty()) return emptySet()
        return repository
            .getMadeByTransactions(transactions, SourceType.RECONCILER)
            .filter { it.relationshipType.id.id == WellKnownIds.RECONCILED_RELATIONSHIP_TYPE_ID }
            .flatMapTo(mutableSetOf()) { relationship -> relationship.members.map { it.transactionId } }
    }

    override suspend fun sameAssetAmount(
        asset: ObservedAssetId,
        amount: BigInteger,
        range: ClosedRange<Instant>,
    ): Set<ObservationId> = matchScope.getTransferIdsByAssetAmount(asset, amount, range)

    override suspend fun touching(
        account: AccountId,
        asset: ObservedAssetId,
        range: ClosedRange<Instant>,
    ): Set<ObservationId> = matchScope.getTransferIdsTouching(account, asset, range)

    override suspend fun feeChargersTouching(
        account: AccountId,
        asset: ObservedAssetId,
        range: ClosedRange<Instant>,
    ): Set<ObservationId> = matchScope.getFeeChargerIdsTouching(account, asset, range)

    override suspend fun tradesLike(trade: ObservedValues.Trade): Set<ObservationId> =
        matchScope.getTradeIdsByPair(trade.fromAccountId, trade.toAccountId, trade.fromAssetId, trade.toAssetId)

    override suspend fun longestApproximateSpan(): Duration =
        loader.approximateType()?.let { matchScope.getLongestApproximateSpan(it) } ?: Duration.ZERO

    override suspend fun sameIdentity(observation: MatchObservation): Set<ObservationId> {
        val family = families[observation.family] ?: return emptySet()
        return buildSet {
            val apiId = observation.identity.apiId
            val apiType = family.apiIdAttributeType
            if (apiId != null && apiType != null) addAll(matchScope.getIdsByAttribute(apiType, apiId))
            // Every record with the same unique key reports its first column alike; the rules compare the rest.
            val type = family.uniqueIdAttributeTypes.firstOrNull { it.toString() in observation.identity.uniqueKey }
            if (type != null) addAll(matchScope.getIdsByAttribute(type, observation.identity.uniqueKey.getValue(type.toString())))
        }
    }
}

package com.moneymanager.domain.repository

import com.moneymanager.bigdecimal.BigInteger
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.ApiSessionId
import com.moneymanager.domain.model.AttributeTypeId
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.TransactionId
import com.moneymanager.domain.model.observation.ObservationId
import com.moneymanager.domain.model.observation.ObservedAssetId
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * What a match sync reads to match only what a write could affect (#1712): what changed since the last sync, the state
 * that sync left, and the stored observations neighbouring a changed one, by the narrow keys the database indexes.
 */
interface MatchScopeReadRepository {
    /**
     * What a match sync has yet to look at: every observation that changed since the last sync, and every observation on a
     * transaction that lost one or had a link written or deleted. Reserved ones included: the caller loads what it needs.
     */
    suspend fun getPendingMatchIds(): Set<ObservationId>

    /** The matching configuration's fingerprint the last sync ran with, or null before the first. */
    suspend fun getMatchFingerprint(): String?

    /** How many observations aren't reserved: what a whole-database match loads. */
    suspend fun countUnreserved(): Long

    /** Transfer observations of [assetId] moving exactly [amount] at a time within [range]. */
    suspend fun getTransferIdsByAssetAmount(
        assetId: ObservedAssetId,
        amount: BigInteger,
        range: ClosedRange<Instant>,
    ): Set<ObservationId>

    /** Transfer observations of [assetId] into or out of [accountId] at a time within [range]. */
    suspend fun getTransferIdsTouching(
        accountId: AccountId,
        assetId: ObservedAssetId,
        range: ClosedRange<Instant>,
    ): Set<ObservationId>

    /** Own movements of records that charge a fee, of [assetId] into or out of [accountId] at a time within [range]. */
    suspend fun getFeeChargerIdsTouching(
        accountId: AccountId,
        assetId: ObservedAssetId,
        range: ClosedRange<Instant>,
    ): Set<ObservationId>

    /** Every observation id, reserved or not, on one of [transactionIds]. */
    suspend fun getObservationIdsOfTransactions(transactionIds: Collection<TransactionId>): Set<ObservationId>

    /** Trade observations from [fromAccountId]'s [fromAssetId] into [toAccountId]'s [toAssetId]. */
    suspend fun getTradeIdsByPair(
        fromAccountId: AccountId,
        toAccountId: AccountId,
        fromAssetId: ObservedAssetId,
        toAssetId: ObservedAssetId,
    ): Set<ObservationId>

    /** How far the longest span of a transfer dated approximately by the attribute type [typeId] runs past its own time. */
    suspend fun getLongestApproximateSpan(typeId: AttributeTypeId): Duration

    /** Observations reporting [value] for the attribute type [typeId]. */
    suspend fun getIdsByAttribute(
        typeId: AttributeTypeId,
        value: String,
    ): Set<ObservationId>

    /** Every observation id of the records of [csvImports] and [apiSessions]. */
    suspend fun getObservationIdsOfSources(
        csvImports: Collection<CsvImportId>,
        apiSessions: Collection<ApiSessionId>,
    ): Set<ObservationId>

    /** The own accounts the last match sync matched each of [containers] with; a container it never matched is absent. */
    suspend fun getMatchedContainerAccounts(containers: Collection<String>): Map<String, Set<AccountId>>

    /** The accounts each of [csvImports]' records book as their own (reconciliation copies left out). */
    suspend fun getOwnAccountsOfCsvImports(csvImports: Collection<CsvImportId>): Map<CsvImportId, Set<AccountId>>

    /** The accounts each of [apiSessions]' records book as their own (reconciliation copies left out). */
    suspend fun getOwnAccountsOfApiSessions(apiSessions: Collection<ApiSessionId>): Map<ApiSessionId, Set<AccountId>>
}

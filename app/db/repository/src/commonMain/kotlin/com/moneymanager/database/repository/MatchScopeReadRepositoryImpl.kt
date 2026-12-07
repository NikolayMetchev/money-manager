package com.moneymanager.database.repository

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigInteger
import com.moneymanager.database.sql.read.MoneyManagerDatabase
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.ApiSessionId
import com.moneymanager.domain.model.AttributeTypeId
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.TransactionId
import com.moneymanager.domain.model.observation.ObservationId
import com.moneymanager.domain.model.observation.ObservedAssetId
import com.moneymanager.domain.repository.MatchScopeReadRepository
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlin.uuid.Uuid

class MatchScopeReadRepositoryImpl(
    database: MoneyManagerDatabase,
) : MatchScopeReadRepository {
    private val queries = database.observationSelectQueries

    override suspend fun getPendingMatchIds(): Set<ObservationId> =
        queries.selectPendingMatchIds().awaitAsList().mapTo(mutableSetOf(), ::ObservationId)

    override suspend fun getMatchFingerprint(): String? = queries.selectMatchFingerprint().awaitAsOneOrNull()

    override suspend fun countUnreserved(): Long = queries.countUnreserved().awaitAsOne()

    override suspend fun getTransferIdsByAssetAmount(
        assetId: ObservedAssetId,
        amount: BigInteger,
        range: ClosedRange<Instant>,
    ): Set<ObservationId> =
        queries
            .selectTransferIdsByAssetAmount(
                assetId.id,
                amount.toString(),
                range.start.toEpochMilliseconds(),
                range.endInclusive.toEpochMilliseconds(),
            ).awaitAsList()
            .mapTo(mutableSetOf(), ::ObservationId)

    override suspend fun getTransferIdsTouching(
        accountId: AccountId,
        assetId: ObservedAssetId,
        range: ClosedRange<Instant>,
    ): Set<ObservationId> =
        queries
            .selectTransferIdsByAccountAsset(
                accountId.id,
                assetId.id,
                range.start.toEpochMilliseconds(),
                range.endInclusive.toEpochMilliseconds(),
            ).awaitAsList()
            .mapTo(mutableSetOf(), ::ObservationId)

    override suspend fun getFeeChargerIdsTouching(
        accountId: AccountId,
        assetId: ObservedAssetId,
        range: ClosedRange<Instant>,
    ): Set<ObservationId> =
        queries
            .selectFeeChargerIdsTouching(
                accountId.id,
                assetId.id,
                range.start.toEpochMilliseconds(),
                range.endInclusive.toEpochMilliseconds(),
            ).awaitAsList()
            .mapTo(mutableSetOf(), ::ObservationId)

    override suspend fun getObservationIdsOfTransactions(transactionIds: Collection<TransactionId>): Set<ObservationId> =
        queryInChunks(transactionIds.map { it.id }, MAX_IDS_PER_QUERY) { chunk ->
            queries.selectObservationIdsOfTransactions(chunk).awaitAsList()
        }.mapTo(mutableSetOf(), ::ObservationId)

    override suspend fun getTradeIdsByPair(
        fromAccountId: AccountId,
        toAccountId: AccountId,
        fromAssetId: ObservedAssetId,
        toAssetId: ObservedAssetId,
    ): Set<ObservationId> =
        queries
            .selectTradeIdsByPair(fromAccountId.id, toAccountId.id, fromAssetId.id, toAssetId.id)
            .awaitAsList()
            .mapTo(mutableSetOf(), ::ObservationId)

    override suspend fun getIdsByAttribute(
        typeId: AttributeTypeId,
        value: String,
    ): Set<ObservationId> = queries.selectIdsByAttribute(typeId.id, value).awaitAsList().mapTo(mutableSetOf(), ::ObservationId)

    override suspend fun getLongestApproximateSpan(typeId: AttributeTypeId): Duration =
        (queries.selectLongestApproximateSpan(typeId.id).awaitAsOneOrNull()?.span ?: 0L).coerceAtLeast(0L).milliseconds

    override suspend fun getObservationIdsOfSources(
        csvImports: Collection<CsvImportId>,
        apiSessions: Collection<ApiSessionId>,
    ): Set<ObservationId> {
        val csv = csvImports.textChunks().flatMap { queries.selectObservationIdsOfCsvImports(it).awaitAsList() }
        val api =
            queryInChunks(apiSessions.map { it.id }, MAX_IDS_PER_QUERY) { queries.selectObservationIdsOfApiSessions(it).awaitAsList() }
        return (csv + api).mapTo(mutableSetOf(), ::ObservationId)
    }

    override suspend fun getMatchedContainerAccounts(containers: Collection<String>): Map<String, Set<AccountId>> =
        containers
            .distinct()
            .chunked(MAX_IDS_PER_QUERY)
            .flatMap { queries.selectMatchedContainerAccounts(it).awaitAsList() }
            .groupBy({ it.container }, { AccountId(it.account_id) })
            .mapValues { it.value.toSet() }

    override suspend fun getOwnAccountsOfCsvImports(csvImports: Collection<CsvImportId>): Map<CsvImportId, Set<AccountId>> =
        csvImports
            .textChunks()
            .flatMap { queries.selectOwnAccountsOfCsvImports(it).awaitAsList() }
            .groupBy({ CsvImportId(Uuid.parse(it.csv_import_id)) }, { AccountId(it.account_id) })
            .mapValues { it.value.toSet() }

    override suspend fun getOwnAccountsOfApiSessions(apiSessions: Collection<ApiSessionId>): Map<ApiSessionId, Set<AccountId>> =
        queryInChunks(apiSessions.map { it.id }, MAX_IDS_PER_QUERY) { queries.selectOwnAccountsOfApiSessions(it).awaitAsList() }
            .groupBy({ ApiSessionId(it.api_session_id) }, { AccountId(it.account_id) })
            .mapValues { it.value.toSet() }
}

/** A staged file's id is text in the database, so it is chunked here rather than by [queryInChunks]. */
private fun Collection<CsvImportId>.textChunks(): List<List<String>> = map { it.id.toString() }.distinct().chunked(MAX_IDS_PER_QUERY)

package com.moneymanager.database.repository

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.coroutines.mapToOneOrNull
import com.moneymanager.database.mapper.TradeMapper
import com.moneymanager.database.sql.read.MoneyManagerDatabase
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AttributeType
import com.moneymanager.domain.model.AttributeTypeId
import com.moneymanager.domain.model.Trade
import com.moneymanager.domain.model.TradeAttribute
import com.moneymanager.domain.model.TradeId
import com.moneymanager.domain.repository.TradeReadRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlin.time.Instant

class TradeReadRepositoryImpl(
    database: MoneyManagerDatabase,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : TradeReadRepository {
    private val selectQueries = database.tradeSelectQueries

    override fun getAttributes(id: TradeId): Flow<List<TradeAttribute>> =
        selectQueries
            .selectAttributes(id.id)
            .asFlow()
            .mapToList(dispatcher)
            .map { rows ->
                rows.map {
                    TradeAttribute(
                        tradeId = TradeId(it.trade_id),
                        attributeType = AttributeType(AttributeTypeId(it.attribute_type_id), it.attribute_type_name),
                        value = it.attribute_value,
                    )
                }
            }

    override fun getTradeById(id: TradeId): Flow<Trade?> =
        selectQueries
            .selectByIds(listOf(id.id), TradeMapper::mapRaw)
            .asFlow()
            .mapToOneOrNull(dispatcher)

    override suspend fun getTradesByIds(ids: Collection<TradeId>): List<Trade> =
        withContext(dispatcher) {
            queryInChunks(ids.map { it.id }, MAX_IDS_PER_QUERY) { chunk ->
                selectQueries.selectByIds(chunk, TradeMapper::mapRaw).awaitAsList()
            }
        }

    override fun getTradesByAccount(accountId: AccountId): Flow<List<Trade>> =
        selectQueries
            .selectByAccount(accountId.id, accountId.id, TradeMapper::mapRaw)
            .asFlow()
            .mapToList(dispatcher)

    override fun getPendingManualTrades(
        entryAttributeTypeName: String,
        assetCode: String,
    ): Flow<List<Trade>> =
        selectQueries
            .selectPendingManualTrades(assetCode, entryAttributeTypeName, TradeMapper::mapRaw)
            .asFlow()
            .mapToList(dispatcher)

    override fun getManualEntryTrades(entryAttributeTypeName: String): Flow<List<Trade>> =
        selectQueries
            .selectManualEntryTrades(entryAttributeTypeName, TradeMapper::mapRaw)
            .asFlow()
            .mapToList(dispatcher)

    override suspend fun countTradesByAccount(accountId: AccountId): Long =
        withContext(dispatcher) {
            selectQueries.countByAccount(accountId.id).awaitAsOne()
        }

    override suspend fun accountsWithTrades(accountIds: Collection<AccountId>): Set<AccountId> =
        withContext(dispatcher) {
            queryInChunks(accountIds.map { it.id }, MAX_IDS_PER_TWO_SIDED_QUERY) { chunk ->
                selectQueries.selectAccountsWithTrades(chunk).awaitAsList()
            }.mapTo(mutableSetOf(), ::AccountId)
        }

    override suspend fun getTradesByAccountsAndDateRange(
        accountIds: Collection<AccountId>,
        minTimestamp: Instant,
        maxTimestamp: Instant,
    ): List<Trade> =
        withContext(dispatcher) {
            val ids = accountIds.map { it.id }.distinct()
            if (ids.isEmpty()) {
                emptyList()
            } else {
                // Chunked like accountsWithTrades: the query names the id list twice (one leg each), so
                // it is bound by the same parameter limit. Distinct because the chunks can overlap on a
                // trade whose two legs fall in different chunks.
                ids
                    .chunked(MAX_IDS_PER_TWO_SIDED_QUERY)
                    .flatMap { chunk ->
                        selectQueries
                            .selectByAccountsAndDateRange(
                                minTimestamp = minTimestamp.toEpochMilliseconds(),
                                maxTimestamp = maxTimestamp.toEpochMilliseconds(),
                                accountIds = chunk,
                                mapper = TradeMapper::mapRaw,
                            ).awaitAsList()
                    }.distinctBy { it.id }
            }
        }
}

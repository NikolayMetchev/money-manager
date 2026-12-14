package com.moneymanager.database.repository

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.database.sql.read.MoneyManagerDatabase
import com.moneymanager.domain.model.AttributeTypeId
import com.moneymanager.domain.model.TradeId
import com.moneymanager.domain.model.TransactionId
import com.moneymanager.domain.model.TransactionKind
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.observation.AttributeOverride
import com.moneymanager.domain.model.observation.ObservationId
import com.moneymanager.domain.model.observation.ObservationPin
import com.moneymanager.domain.model.observation.ObservationSplit
import com.moneymanager.domain.model.observation.TransferField
import com.moneymanager.domain.repository.PersonOverrideReadRepository

class PersonOverrideReadRepositoryImpl(
    database: MoneyManagerDatabase,
) : PersonOverrideReadRepository {
    private val queries = database.personOverrideSelectQueries

    override suspend fun getTransferOverridesOf(transferIds: Collection<TransferId>): Map<TransferId, Map<TransferField, String>> =
        queryInChunks(transferIds.map { it.id }, MAX_IDS_PER_QUERY) { ids ->
            queries
                .selectTransferOverrides(ids) { id, field, value -> Triple(TransferId(id), TransferField.fromColumn(field), value) }
                .awaitAsList()
        }.groupBy({ it.first }, { it.second to it.third }).mapValues { [_, fields] -> fields.toMap() }

    override suspend fun getTransferAttributeOverridesOf(transferIds: Collection<TransferId>): Map<TransferId, List<AttributeOverride>> {
        val ids = transferIds.map { it.id }
        val set =
            queryInChunks(ids, MAX_IDS_PER_QUERY) { chunk ->
                queries
                    .selectTransferAttributeOverrides(chunk) { id, typeId, groupKey, value ->
                        TransferId(id) to AttributeOverride.Set(AttributeTypeId(typeId), groupKey, value)
                    }.awaitAsList()
            }
        val removed =
            queryInChunks(ids, MAX_IDS_PER_QUERY) { chunk ->
                queries
                    .selectTransferAttributeRemovals(chunk) { id, typeId, groupKey ->
                        TransferId(id) to AttributeOverride.Removed(AttributeTypeId(typeId), groupKey)
                    }.awaitAsList()
            }
        return byTransaction(set + removed)
    }

    override suspend fun getTradeAttributeOverridesOf(tradeIds: Collection<TradeId>): Map<TradeId, List<AttributeOverride>> {
        val ids = tradeIds.map { it.id }
        val set =
            queryInChunks(ids, MAX_IDS_PER_QUERY) { chunk ->
                queries
                    .selectTradeAttributeOverrides(chunk) { id, typeId, value ->
                        TradeId(id) to AttributeOverride.Set(AttributeTypeId(typeId), "", value)
                    }.awaitAsList()
            }
        val removed =
            queryInChunks(ids, MAX_IDS_PER_QUERY) { chunk ->
                queries
                    .selectTradeAttributeRemovals(chunk) { id, typeId ->
                        TradeId(id) to AttributeOverride.Removed(AttributeTypeId(typeId), "")
                    }.awaitAsList()
            }
        return byTransaction(set + removed)
    }

    private fun <T> byTransaction(overrides: List<Pair<T, AttributeOverride>>): Map<T, List<AttributeOverride>> =
        overrides.groupBy({ it.first }, { it.second }).mapValues { [_, list] -> list.sortedWith(BY_TYPE_AND_GROUP) }

    override suspend fun getOverriddenTransactions(): Set<TransactionId> =
        queries.selectOverriddenTransactions { id, kind -> transactionIdOf(TransactionKind.valueOf(kind), id) }.awaitAsList().toSet()

    override suspend fun getPins(observationIds: Collection<ObservationId>): List<ObservationPin> =
        queries
            .selectPins(observationIds.map { it.id }) { observationId, transactionId, kind ->
                ObservationPin(ObservationId(observationId), transactionIdOf(TransactionKind.valueOf(kind), transactionId))
            }.awaitAsList()

    override suspend fun getPinsOnTransactions(transactionIds: Collection<TransactionId>): List<ObservationPin> =
        if (transactionIds.isEmpty()) {
            emptyList()
        } else {
            queries
                .selectPinsOnTransactions(transactionIds.map { it.id }) { observationId, transactionId, kind ->
                    ObservationPin(ObservationId(observationId), transactionIdOf(TransactionKind.valueOf(kind), transactionId))
                }.awaitAsList()
        }

    override suspend fun getAllPins(): List<ObservationPin> =
        queries
            .selectAllPins { observationId, transactionId, kind ->
                ObservationPin(ObservationId(observationId), transactionIdOf(TransactionKind.valueOf(kind), transactionId))
            }.awaitAsList()

    override suspend fun getAllSplits(): Set<ObservationSplit> =
        queries
            .selectAllSplits { a, b -> ObservationSplit(ObservationId(a), ObservationId(b)) }
            .awaitAsList()
            .toSet()

    override suspend fun getSplits(observationIds: Collection<ObservationId>): Set<ObservationSplit> =
        queries
            .selectSplits(observationIds.map { it.id }) { a, b -> ObservationSplit(ObservationId(a), ObservationId(b)) }
            .awaitAsList()
            .toSet()

    private companion object {
        val BY_TYPE_AND_GROUP = compareBy<AttributeOverride>({ it.typeId.id }, { it.groupKey })
    }
}

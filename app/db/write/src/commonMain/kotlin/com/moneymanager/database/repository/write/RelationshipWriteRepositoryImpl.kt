package com.moneymanager.database.repository.write

import com.moneymanager.database.write.MoneyManagerDatabaseWrapper
import com.moneymanager.database.write.insertRelationship
import com.moneymanager.domain.model.DeviceId
import com.moneymanager.domain.model.RelationshipId
import com.moneymanager.domain.model.RelationshipMember
import com.moneymanager.domain.model.RelationshipTypeId
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.TransactionId
import com.moneymanager.domain.repository.RelationshipReadRepository
import com.moneymanager.domain.repository.write.RelationshipWrite
import com.moneymanager.domain.repository.write.RelationshipWriteRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class RelationshipWriteRepositoryImpl(
    private val database: MoneyManagerDatabaseWrapper,
    private val deviceId: DeviceId,
    reader: RelationshipReadRepository,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : RelationshipWriteRepository,
    RelationshipReadRepository by reader {
    private val writeQueries = database.relationshipWriteQueries

    override suspend fun create(
        typeId: RelationshipTypeId,
        members: List<RelationshipMember>,
        source: Source,
    ): RelationshipId? =
        withContext(dispatcher) {
            writeQueries.transactionWithResult {
                database
                    .insertRelationship(deviceId, typeId.id, members.map { it.transactionId.id to it.role }, source)
                    ?.let(::RelationshipId)
            }
        }

    override suspend fun apply(writes: List<RelationshipWrite>): Unit =
        withContext(dispatcher) {
            writeQueries.transaction {
                val transactionsToPin = mutableSetOf<Long>()
                writes.forEach { write ->
                    when (write) {
                        is RelationshipWrite.Create -> {
                            val members = write.members.map { it.transactionId.id to it.role }
                            database.insertRelationship(
                                deviceId,
                                write.typeId.id,
                                members,
                                write.source,
                                write.excludesRelated,
                            )
                            if (write.pinObservations) members.mapTo(transactionsToPin) { it.first }
                        }

                        is RelationshipWrite.Delete -> {
                            writeQueries.deleteById(write.id.id)
                        }
                    }
                }
                for (ids in transactionsToPin.chunked(MAX_PIN_TRANSACTION_IDS)) {
                    database.personOverrideWriteQueries.pinObservationsOfTransactions(ids)
                }
            }
        }

    override suspend fun delete(id: RelationshipId): Unit =
        withContext(dispatcher) {
            writeQueries.deleteById(id.id)
        }

    override suspend fun reserveImportMadeOf(transactionIds: Collection<TransactionId>): Unit =
        withContext(dispatcher) {
            writeQueries.transaction {
                transactionIds.map { it.id }.chunked(MAX_PIN_TRANSACTION_IDS).forEach { writeQueries.reserveImportMadeOf(it) }
            }
        }

    override suspend fun deleteReserved(transactionIds: Collection<TransactionId>): Unit =
        withContext(dispatcher) {
            writeQueries.transaction {
                transactionIds.map { it.id }.chunked(MAX_PIN_TRANSACTION_IDS).forEach { writeQueries.deleteReservedOn(it) }
            }
        }
}

// Stay within SQLite's default bind limit for a single statement.
private const val MAX_PIN_TRANSACTION_IDS = 999

package com.moneymanager.database.repository.write

import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.write.MoneyManagerDatabaseWrapper
import com.moneymanager.domain.model.RelationshipTypeId
import com.moneymanager.domain.repository.RelationshipTypeReadRepository
import com.moneymanager.domain.repository.write.RelationshipTypeWriteRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class RelationshipTypeWriteRepositoryImpl(
    database: MoneyManagerDatabaseWrapper,
    reader: RelationshipTypeReadRepository,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : RelationshipTypeWriteRepository,
    RelationshipTypeReadRepository by reader {
    private val selectQueries = database.relationshipTypeSelectQueries
    private val writeQueries = database.relationshipTypeWriteQueries

    override suspend fun getOrCreate(name: String): RelationshipTypeId =
        withContext(dispatcher) {
            writeQueries.transactionWithResult {
                val existing = selectQueries.selectByName(name).awaitAsOneOrNull()
                existing?.let { RelationshipTypeId(it.id) }
                    ?: run {
                        writeQueries.insert(name)
                        val newId = selectQueries.selectByName(name).awaitAsOne().id
                        RelationshipTypeId(newId)
                    }
            }
        }
}

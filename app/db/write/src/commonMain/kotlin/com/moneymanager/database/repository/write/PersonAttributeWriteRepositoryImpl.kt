package com.moneymanager.database.repository.write

import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.database.write.MoneyManagerDatabaseWrapper
import com.moneymanager.domain.model.AttributeTypeId
import com.moneymanager.domain.model.PersonId
import com.moneymanager.domain.repository.PersonAttributeReadRepository
import com.moneymanager.domain.repository.write.PersonAttributeWriteRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class PersonAttributeWriteRepositoryImpl(
    private val database: MoneyManagerDatabaseWrapper,
    reader: PersonAttributeReadRepository,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : PersonAttributeWriteRepository,
    PersonAttributeReadRepository by reader {
    private val writeQueries = database.personAttributeWriteQueries

    override suspend fun insert(
        personId: PersonId,
        attributeTypeId: AttributeTypeId,
        value: String,
        groupKey: String,
    ): Long =
        withContext(dispatcher) {
            writeQueries.transactionWithResult {
                writeQueries.insert(personId.id, attributeTypeId.id, value, groupKey)
                writeQueries.selectLastInsertedId().awaitAsOne()
            }
        }

    override suspend fun insertInCreationMode(
        personId: PersonId,
        attributeTypeId: AttributeTypeId,
        value: String,
        groupKey: String,
    ): Long =
        withContext(dispatcher) {
            writeQueries.transactionWithResult {
                database.beginCreationMode()
                try {
                    writeQueries.insert(personId.id, attributeTypeId.id, value, groupKey)
                    writeQueries.selectLastInsertedId().awaitAsOne()
                } finally {
                    database.endCreationMode()
                }
            }
        }

    override suspend fun updateValue(
        id: Long,
        newValue: String,
    ): Unit =
        withContext(dispatcher) {
            writeQueries.updateValue(newValue, id)
        }

    override suspend fun delete(id: Long): Unit =
        withContext(dispatcher) {
            writeQueries.deleteById(id)
        }
}

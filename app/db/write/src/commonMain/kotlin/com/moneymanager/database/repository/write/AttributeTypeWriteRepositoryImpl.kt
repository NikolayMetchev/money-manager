package com.moneymanager.database.repository.write

import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.write.MoneyManagerDatabaseWrapper
import com.moneymanager.domain.model.AttributeTypeId
import com.moneymanager.domain.repository.AttributeTypeReadRepository
import com.moneymanager.domain.repository.write.AttributeTypeWriteRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class AttributeTypeWriteRepositoryImpl(
    database: MoneyManagerDatabaseWrapper,
    reader: AttributeTypeReadRepository,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : AttributeTypeWriteRepository,
    AttributeTypeReadRepository by reader {
    private val selectQueries = database.attributeTypeSelectQueries
    private val writeQueries = database.attributeTypeWriteQueries

    override suspend fun getOrCreate(name: String): AttributeTypeId =
        withContext(dispatcher) {
            writeQueries.transactionWithResult {
                // Try to find existing
                val existing = selectQueries.selectByName(name).awaitAsOneOrNull()
                existing?.let { AttributeTypeId(it.id) }
                    ?: run {
                        // Insert and get the new ID
                        writeQueries.insert(name)
                        val newId = selectQueries.selectByName(name).awaitAsOne().id
                        AttributeTypeId(newId)
                    }
            }
        }
}

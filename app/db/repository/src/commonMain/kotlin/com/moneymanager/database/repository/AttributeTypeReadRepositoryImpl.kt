package com.moneymanager.database.repository

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.coroutines.mapToOneOrNull
import com.moneymanager.database.sql.read.MoneyManagerDatabase
import com.moneymanager.domain.model.AttributeType
import com.moneymanager.domain.model.AttributeTypeId
import com.moneymanager.domain.repository.AttributeTypeReadRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class AttributeTypeReadRepositoryImpl(
    database: MoneyManagerDatabase,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : AttributeTypeReadRepository {
    private val selectQueries = database.attributeTypeSelectQueries

    override fun getAll(): Flow<List<AttributeType>> =
        selectQueries
            .selectAll()
            .asFlow()
            .mapToList(dispatcher)
            .map { list ->
                list.map { row ->
                    AttributeType(
                        id = AttributeTypeId(row.id),
                        name = row.name,
                    )
                }
            }

    override fun getById(id: AttributeTypeId): Flow<AttributeType?> =
        selectQueries
            .selectById(id.id)
            .asFlow()
            .mapToOneOrNull(dispatcher)
            .map { row ->
                row?.let {
                    AttributeType(
                        id = AttributeTypeId(it.id),
                        name = it.name,
                    )
                }
            }

    override fun getByName(name: String): Flow<AttributeType?> =
        selectQueries
            .selectByName(name)
            .asFlow()
            .mapToOneOrNull(dispatcher)
            .map { row ->
                row?.let {
                    AttributeType(
                        id = AttributeTypeId(it.id),
                        name = it.name,
                    )
                }
            }
}

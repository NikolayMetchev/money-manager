package com.moneymanager.database.repository

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.domain.model.setup.CategoryEntry
import com.moneymanager.domain.model.setup.CategoryNode
import com.moneymanager.domain.repository.CategoryReadRepository

class CategoryReadRepositoryImpl(
    private val database: LedgerDatabase,
) : CategoryReadRepository {
    override suspend fun nodes(): List<CategoryNode> =
        database.read.queriesQueries.categoryTree().awaitAsList().map {
            CategoryNode(it.id, it.name, it.parent_id.takeIf { parent -> parent != 0L })
        }

    override suspend fun categories(): List<CategoryEntry> =
        database.transactionWithResult {
            val nodes = nodes()
            val given =
                database.read.queriesQueries
                    .everyTransactionCategory()
                    .awaitAsList()
                    .groupingBy { it.category_id }
                    .eachCount()
            val inside = nodes.groupBy { it.parent }

            fun payments(category: Long): Int = (given[category] ?: 0) + inside[category].orEmpty().sumOf { payments(it.id) }
            nodes.map { CategoryEntry(it.id, it.name, it.parent, payments(it.id)) }
        }
}

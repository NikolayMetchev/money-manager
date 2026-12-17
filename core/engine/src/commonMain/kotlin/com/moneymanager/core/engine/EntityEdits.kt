package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import kotlin.time.Instant

/** Records both sides of a display name edit in the entity's history. */
suspend fun MoneyManagerDatabase.renameEntity(
    id: Long,
    name: String,
    at: Instant,
): Boolean {
    val trimmed = name.trim()
    require(trimmed.isNotEmpty()) { "An entity name is required" }
    return this.transactionWithResult {
        val queries = entitiesQueries
        val before = queries.entityName(id).awaitAsOne()
        if (before == trimmed) return@transactionWithResult false
        ledgerQueries.insertChange(at.toString())
        val change = ledgerQueries.lastId().awaitAsOne()
        queries.addNameHistory(change, id, "REMOVED", before)
        queries.setEntityName(trimmed, id)
        queries.addNameHistory(change, id, "ADDED", trimmed)
        ledgerQueries.renewMark()
        true
    }
}

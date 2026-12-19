package com.moneymanager.core.db

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** Save a complete strategy under its stable name, including bringing a hidden strategy back. */
suspend fun MoneyManagerDatabase.saveImportStrategy(
    name: String,
    definition: String,
): Long =
    this.transactionWithResult {
        require(name.isNotBlank())
        require(Json.parseToJsonElement(definition) is JsonObject) { "A strategy must be a JSON object" }
        strategiesQueries.saveStrategy(name.trim(), definition)
        val strategy = strategiesQueries.strategyByName(name.trim()).awaitAsOne().id
        strategiesQueries.restoreStrategy(strategy)
        ledgerQueries.renewMark()
        strategy
    }

suspend fun MoneyManagerDatabase.removeImportStrategy(name: String): Boolean =
    this.transactionWithResult {
        val strategy: Long? =
            this@removeImportStrategy
                .strategiesQueries
                .strategyIdByName(name)
                .awaitAsList()
                .singleOrNull()
        if (strategy == null) return@transactionWithResult false
        if (strategiesQueries.strategyIsUsed(strategy).awaitAsOne()) {
            strategiesQueries.hideStrategy(strategy)
        } else {
            strategiesQueries.deleteStrategy(strategy)
        }
        ledgerQueries.renewMark()
        true
    }

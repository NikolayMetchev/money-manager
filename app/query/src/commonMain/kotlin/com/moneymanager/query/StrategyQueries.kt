package com.moneymanager.query

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.LedgerDatabase

class StrategyQueries(
    private val database: LedgerDatabase,
) {
    suspend fun requireId(name: String): Long =
        database.read.strategiesQueries
            .strategyByName(name)
            .awaitAsOne()
            .id

    suspend fun definition(name: String): String? =
        database.read.strategiesQueries
            .strategyByName(name)
            .awaitAsOneOrNull()
            ?.definition

    suspend fun sourcesReadWithStrategy(name: String): List<Long> =
        database.read.strategiesQueries
            .sourcesReadWithStrategy(name)
            .awaitAsList()

    suspend fun chosenAccount(source: Long): Long? =
        database.read.strategiesQueries
            .chosenAccount(source)
            .awaitAsOneOrNull()

    suspend fun ownLineAccounts(source: Long): List<Long> =
        database.read.strategiesQueries
            .ownLineAccounts(source)
            .awaitAsList()

    suspend fun strategyNames(): Set<String> =
        database.read.queriesQueries
            .strategyList()
            .awaitAsList()
            .mapTo(mutableSetOf()) { it.name.lowercase() }
}

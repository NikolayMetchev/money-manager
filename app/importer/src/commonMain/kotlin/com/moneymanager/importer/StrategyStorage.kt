package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.writer.write
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.time.Instant

/** Save a complete strategy under its stable name, including bringing a hidden strategy back. */
suspend fun LedgerDatabase.saveImportStrategy(
    name: String,
    definition: String,
): Long =
    this.transactionWithResult {
        require(name.isNotBlank())
        require(Json.parseToJsonElement(definition) is JsonObject) { "A strategy must be a JSON object" }
        write.strategiesQueries.saveStrategy(name.trim(), definition)
        val strategy =
            read.strategiesQueries
                .strategyByName(name.trim())
                .awaitAsOne()
                .id
        write.strategiesQueries.restoreStrategy(strategy)
        write.ledgerQueries.renewMark()
        strategy
    }

/**
 * Gives the stored strategy [name] the name [newName], with everything that was read with it and its connections. False if
 * none is stored under [name]. A name that another stored strategy has, even a removed one, is refused.
 */
suspend fun LedgerDatabase.renameImportStrategy(
    name: String,
    newName: String,
): Boolean =
    this.transactionWithResult {
        require(newName.isNotBlank()) { "A strategy has a name" }
        val strategy =
            read.strategiesQueries
                .strategyByName(name)
                .awaitAsList()
                .singleOrNull() ?: return@transactionWithResult false
        val taken =
            read.strategiesQueries
                .strategyIdByName(newName.trim())
                .awaitAsList()
                .singleOrNull()
        require(taken == null || taken == strategy.id) { "There is a strategy called ${newName.trim()} already" }
        write.strategiesQueries.renameStrategy(newName.trim(), strategy.id)
        write.strategiesQueries.renameReadings(newName.trim(), strategy.name)
        write.ledgerQueries.renewMark()
        true
    }

/**
 * Removes a stored strategy. One that something was read with, or that a connection uses, is only no longer offered, and so is
 * one to [keep], such as one that came with the app, which would otherwise be offered again.
 */
suspend fun LedgerDatabase.removeImportStrategy(
    name: String,
    keep: Boolean = false,
): Boolean =
    this.transactionWithResult {
        val strategy: Long? =
            this@removeImportStrategy
                .read.strategiesQueries
                .strategyIdByName(name)
                .awaitAsList()
                .singleOrNull()
        if (strategy == null) return@transactionWithResult false
        if (keep || read.strategiesQueries.strategyIsUsed(strategy).awaitAsOne()) {
            write.strategiesQueries.hideStrategy(strategy)
        } else {
            write.strategiesQueries.deleteStrategy(strategy)
        }
        write.ledgerQueries.renewMark()
        true
    }

/** Connection names identify a particular provider login for the lifetime of its downloads. */
suspend fun LedgerDatabase.registerConnection(
    name: String,
    strategyId: Long,
): Long =
    transactionWithResult {
        require(name.isNotBlank())
        val existing =
            read.strategiesQueries
                .connectionByName(name.trim())
                .awaitAsList()
                .singleOrNull()
        require(existing == null || existing.strategy_id == strategyId) { "This name is already used by another strategy" }
        if (existing == null) {
            write.strategiesQueries.saveConnection(strategyId, name.trim())
            write.ledgerQueries.renewMark()
        } else if (read.strategiesQueries.connectionIsRemoved(existing.id).awaitAsOne()) {
            write.strategiesQueries.restoreConnection(existing.id)
            write.ledgerQueries.renewMark()
        }
        read.strategiesQueries
            .connectionByName(name.trim())
            .awaitAsOne()
            .id
    }

/** A name that another connection has, even a removed one, is refused. */
suspend fun LedgerDatabase.renameConnection(
    connection: Long,
    name: String,
): Unit =
    this.transaction {
        require(name.isNotBlank()) { "A connection has a name" }
        val taken =
            read.strategiesQueries
                .connectionByName(name.trim())
                .awaitAsList()
                .singleOrNull()
        require(taken == null || taken.id == connection) { "There is a connection called ${name.trim()} already" }
        write.strategiesQueries.renameConnection(name.trim(), connection)
        write.ledgerQueries.renewMark()
    }

/** Removes a connection. One with downloads is only no longer offered, so that they still say where they came from. */
suspend fun LedgerDatabase.removeConnection(connection: Long): Unit =
    this.transaction {
        write.strategiesQueries.clearConnectionUnasked(connection)
        if (read.strategiesQueries.connectionIsUsed(connection).awaitAsOne()) {
            write.strategiesQueries.hideConnection(connection)
        } else {
            write.strategiesQueries.deleteConnection(connection)
        }
        write.ledgerQueries.renewMark()
    }

/** Whether [connection]'s downloads are added without asking. */
suspend fun LedgerDatabase.setConnectionUnasked(
    connection: Long,
    unasked: Boolean,
): Unit =
    this.transaction {
        if (unasked) {
            write.strategiesQueries.setConnectionUnasked(connection)
        } else {
            write.strategiesQueries
                .clearConnectionUnasked(connection)
        }
        write.ledgerQueries.renewMark()
    }

/** Why [connection]'s last download failed, kept so that To do can ask about it. With no [message], it didn't. */
suspend fun LedgerDatabase.setConnectionProblem(
    connection: Long,
    at: Instant,
    message: String?,
): Unit =
    this.transaction {
        val before = read.strategiesQueries.connectionProblem(connection).awaitAsOneOrNull()
        if (message == before) return@transaction
        if (message == null) {
            write.strategiesQueries.clearConnectionProblem(connection)
        } else {
            write.strategiesQueries.saveConnectionProblem(connection, at.toString(), message)
        }
        write.ledgerQueries.renewMark()
    }

/** What the strategy [name] was when it last agreed with the library. With no [checksum], it isn't known there any more. */
suspend fun LedgerDatabase.setLibraryBaseline(
    name: String,
    checksum: String?,
) {
    if (checksum == null) {
        write.strategiesQueries.forgetLibraryBaseline(name)
    } else {
        write.strategiesQueries.saveLibraryBaseline(name, checksum)
    }
}

/** Keeps what was added from the catalogue, by which it is told whether the catalogue has a newer one. */
suspend fun LedgerDatabase.rememberAddedFromCatalogue(
    kind: String,
    name: String,
    checksum: String,
) {
    write.cataloguesQueries.saveAddedFromCatalogue(kind, name, checksum)
}

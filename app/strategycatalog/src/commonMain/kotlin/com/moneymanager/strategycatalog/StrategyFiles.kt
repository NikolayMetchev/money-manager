package com.moneymanager.strategycatalog

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.builtin.builtInStrategies
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.credentialvault.VaultState
import com.moneymanager.csvimporter.StrategyException
import com.moneymanager.csvimporter.StrategyJson
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.importer.removeImportStrategy
import com.moneymanager.importer.renameImportStrategy
import com.moneymanager.importer.saveImportStrategy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.time.Clock
import kotlin.time.Instant

/** A strategy kept in this database, or the reason it can no longer be read and needs to be replaced. */
sealed interface StoredStrategy {
    val name: String

    data class Readable(
        val strategy: Strategy,
    ) : StoredStrategy {
        override val name: String get() = strategy.name

        /** Always the same text for the same strategy, so two equal strategies are equal files. */
        val file: String get() = StrategyJson.write(strategy)
    }

    data class Unreadable(
        override val name: String,
        val problems: List<String>,
    ) : StoredStrategy
}

/** What adding a strategy file would do, shown before it is done. */
data class StrategyAddition(
    val strategy: Strategy,
    /** Null when no strategy of this name is stored, or the stored one can't be read. */
    val replaces: Strategy?,
    /** Where the file differs from the stored strategy of its name: `recognise.columns`, `rules[2]`. */
    val differences: List<String>,
) {
    val unchanged: Boolean get() = replaces != null && differences.isEmpty()
}

/** Strategies as files: written the same way every time, and added by name. */
class StrategyFiles(
    private val database: LedgerDatabase,
    private val clock: () -> Instant = { Clock.System.now() },
) {
    /** Every strategy that is offered, by name. Removed ones aren't. */
    suspend fun stored(): List<StoredStrategy> =
        database.read.strategiesQueries
            .availableStrategies()
            .awaitAsList()
            .map { stored(it.name, it.definition) }

    /** The file to give to someone, or null if no strategy of that name is offered. */
    suspend fun export(name: String): String? =
        (stored().firstOrNull { it.name.equals(name.trim(), ignoreCase = true) } as? StoredStrategy.Readable)?.file

    /** Reads [text], refusing a field this version doesn't know, and says what it would replace. */
    suspend fun preview(text: String): StrategyAddition {
        val strategy = StrategyJson.read(text)
        val old = stored().firstOrNull { it.name.equals(strategy.name, ignoreCase = true) } as? StoredStrategy.Readable
        // Names are kept as first written, so one that differs only in case replaces the strategy without renaming it.
        return StrategyAddition(strategy, old?.strategy, old?.let { differences(it.strategy, strategy.copy(name = it.name)) }.orEmpty())
    }

    /** Adds [text], replacing the strategy of its name and bringing back a removed one. */
    suspend fun add(text: String): Long = save(StrategyJson.read(text))

    /**
     * Stops offering the strategy [name]. One that came with the app is remembered as removed, also if this database had no
     * copy of it, so that it isn't used again until it is added. False if there is none of that name.
     */
    suspend fun remove(name: String): Boolean =
        database.transactionWithResult {
            val builtIn = builtInStrategies.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }
            if (builtIn != null &&
                database.read.strategiesQueries
                    .strategyByName(builtIn.name)
                    .awaitAsList()
                    .isEmpty()
            ) {
                save(builtIn)
            }
            database.removeImportStrategy(name.trim(), keep = builtIn != null)
        }

    /**
     * Goes back to the strategy [name] as it came with the app. A copy that read something, or that a connection uses, is
     * saved over; any other is taken away. False if no strategy of that name came with the app.
     */
    suspend fun backToBuiltIn(name: String): Boolean =
        database.transactionWithResult {
            val builtIn =
                builtInStrategies.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }
                    ?: return@transactionWithResult false
            val id =
                database.read.strategiesQueries
                    .strategyIdByName(builtIn.name)
                    .awaitAsList()
                    .singleOrNull()
            if (id != null &&
                !database.read.strategiesQueries
                    .strategyIsUsed(id)
                    .awaitAsOne()
            ) {
                database.removeImportStrategy(builtIn.name)
            } else {
                save(builtIn)
            }
            true
        }

    /**
     * Renames a stored strategy, with its files, its connections and their secrets in [vault]. False if none is stored under
     * [name]. The library in the cloud then sees one removed and one added.
     */
    suspend fun rename(
        name: String,
        newName: String,
        vault: CredentialVault,
    ): Boolean {
        val connections =
            database.read.strategiesQueries
                .connections()
                .awaitAsList()
                .filter { it.strategy_name.equals(name, ignoreCase = true) }
        val old = connections.firstOrNull()?.strategy_name
        // Unlocked before anything changes, so that the secrets can't be left behind.
        if (old != null && vault.state.value !is VaultState.NoFile) vault.requireUnlocked("Rename $old")
        if (!database.renameImportStrategy(name, newName)) return false
        if (old != null && vault.state.value !is VaultState.NoFile) {
            vault.update("Rename $old") { bundle ->
                connections.fold(bundle) { updated, connection ->
                    val credential = updated.apiCredential(old, connection.name) ?: return@fold updated
                    val now = clock().toEpochMilliseconds()
                    updated
                        .withoutApiCredential(old, now, connection.name)
                        .withApiCredential(credential.copy(strategyName = newName.trim(), createdAtEpochMillis = now))
                }
            }
        }
        return true
    }

    internal suspend fun save(strategy: Strategy): Long {
        val definition = Json.parseToJsonElement(StrategyJson.write(strategy)).jsonObject
        return database.saveImportStrategy(strategy.name, JsonObject(definition - "name").toString())
    }
}

internal fun stored(
    name: String,
    definition: String,
): StoredStrategy =
    try {
        val withoutName = Json.parseToJsonElement(definition) as JsonObject
        val named = JsonObject(mapOf("name" to JsonPrimitive(name)) + withoutName)
        StoredStrategy.Readable(StrategyJson.read(named.toString()))
    } catch (e: StrategyException) {
        StoredStrategy.Unreadable(name, e.problems)
    }

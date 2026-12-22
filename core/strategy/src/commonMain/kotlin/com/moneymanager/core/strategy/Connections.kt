package com.moneymanager.core.strategy

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.core.db.registerConnection
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.credentialvault.StoredApiCredential
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.time.Clock
import kotlin.time.Instant

data class Connection(
    val id: Long,
    val name: String,
    val strategy: Strategy,
) {
    @Suppress("unused") // The connection setup UI reads these provider instructions.
    val instructions: Connect? get() = strategy.api?.connect
    val requiredSecrets: List<String> get() = requireNotNull(strategy.api).auth.secrets
}

/** A login's public identity lives in the ledger; its proof of identity lives in the vault. */
class Connections(
    private val database: MoneyManagerDatabase,
    private val vault: CredentialVault,
    private val clock: () -> Instant = { Clock.System.now() },
) {
    suspend fun register(
        name: String,
        strategyName: String,
    ): Connection =
        database.transactionWithResult {
            require(name.isNotBlank())
            val stored = database.strategiesQueries.strategyByName(strategyName).awaitAsOne()
            val strategy = readStrategy(stored.name, stored.definition)
            requireNotNull(strategy.api) { "This strategy does not download" }
            database.registerConnection(name, stored.id)
            val saved = database.strategiesQueries.connectionByName(name.trim()).awaitAsOne()
            Connection(saved.id, saved.name, strategy)
        }

    suspend fun list(): List<Connection> =
        database.strategiesQueries.connections().awaitAsList().map { row ->
            val stored = database.strategiesQueries.strategyByName(row.strategy_name).awaitAsOne()
            Connection(row.id, row.name, readStrategy(stored.name, stored.definition))
        }

    /** Recreate the connections of installed strategies from an unlocked credentials file. */
    suspend fun restore(): List<Connection> {
        val bundle = vault.requireUnlocked("Restore API connections")
        return bundle.apiCredentials.mapNotNull { credential ->
            val name = credential.connectionName ?: return@mapNotNull null
            val stored =
                database.strategiesQueries.strategyByName(credential.strategyName).awaitAsOneOrNull()
                    ?: return@mapNotNull null
            if (readStrategy(stored.name, stored.definition).api == null) return@mapNotNull null
            val existing = database.strategiesQueries.connectionByName(name).awaitAsOneOrNull()
            if (existing != null) return@mapNotNull null
            register(name, stored.name)
        }
    }

    suspend fun saveSecrets(
        connection: Connection,
        secrets: Map<String, String>,
    ) {
        require(secrets.keys == connection.requiredSecrets.toSet()) { "Supply exactly the secrets this strategy requires" }
        require(secrets.values.none { it.isBlank() }) { "Secrets must not be blank" }
        vault.update("Sign in to ${connection.name}") { bundle ->
            bundle.withApiCredential(
                StoredApiCredential(
                    strategyName = connection.strategy.name,
                    token = "",
                    createdAtEpochMillis = clock().toEpochMilliseconds(),
                    connectionName = connection.name,
                    secrets = secrets.toMap(),
                ),
            )
        }
    }

    suspend fun forgetSecrets(connection: Connection) {
        vault.update("Sign out of ${connection.name}") { bundle ->
            bundle.withoutApiCredential(
                connection.strategy.name,
                clock().toEpochMilliseconds(),
                connection.name,
            )
        }
    }

    suspend fun downloader(
        connection: Connection,
        http: HttpTransport = PlatformTransport(),
    ): Downloader {
        val secrets =
            if (connection.requiredSecrets.isEmpty()) {
                emptyMap()
            } else {
                vault
                    .requireUnlocked("Download from ${connection.name}")
                    .apiCredential(connection.strategy.name, connection.name)
                    ?.secrets
                    .orEmpty()
            }
        connection.requiredSecrets.forEach { name ->
            if (secrets[name].isNullOrBlank()) throw MissingSecretException(name)
        }
        return Downloader(connection.strategy, secrets, http, clock)
    }

    private fun readStrategy(
        name: String,
        definition: String,
    ): Strategy {
        val objectWithoutName = Json.parseToJsonElement(definition) as JsonObject
        return StrategyJson.read(JsonObject(objectWithoutName + ("name" to JsonPrimitive(name))).toString())
    }
}

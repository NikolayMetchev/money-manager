package com.moneymanager.core.strategy

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.core.db.registerConnection
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.engine.DownloadBatch
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.credentialvault.StoredApiCredential
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.time.Clock
import kotlin.time.Instant

data class Connection(
    val id: Long,
    val name: String,
    val strategy: Strategy,
    /** Its downloads are added without asking. */
    val unasked: Boolean = false,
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

    suspend fun list(): List<Connection> = database.connections()

    /** Says whether [connection]'s downloads are added without asking. */
    suspend fun setUnasked(
        connection: Connection,
        unasked: Boolean,
    ) {
        database.transaction {
            if (unasked) {
                database.strategiesQueries.setConnectionUnasked(connection.id)
            } else {
                database.strategiesQueries.clearConnectionUnasked(connection.id)
            }
            database.ledgerQueries.renewMark()
        }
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
                    // Given for where the strategy that was shown sends them.
                    servers = connection.strategy.secretServers().sorted(),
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

    /**
     * The servers that [connection]'s strategy, or a [draft] of it, would send its secrets to and that they weren't given
     * for: a person is told them, and agrees with [allowServers], before anything is sent there.
     */
    suspend fun serversToAgree(
        connection: Connection,
        draft: Strategy = connection.strategy,
    ): Set<String> = draft.secretServers() - credential(connection)?.servers.orEmpty().toSet()

    /** Records that a person agreed to [connection]'s secrets being sent to [servers] too, which they were shown. */
    suspend fun allowServers(
        connection: Connection,
        servers: Set<String>,
    ) {
        vault.update("Sign in to ${connection.name}") { bundle ->
            val credential = requireNotNull(bundle.apiCredential(connection.strategy.name, connection.name)) { "It has no secrets" }
            bundle.withApiCredential(
                credential.copy(
                    servers = (credential.servers + servers).distinct().sorted(),
                    // The newer of two copies wins when they are merged, and this is newer.
                    createdAtEpochMillis = clock().toEpochMilliseconds(),
                ),
            )
        }
    }

    private suspend fun credential(connection: Connection): StoredApiCredential? =
        if (connection.requiredSecrets.isEmpty()) {
            null
        } else {
            vault.requireUnlocked("Download from ${connection.name}").apiCredential(connection.strategy.name, connection.name)
        }

    /** The secrets of [connection] for [draft], and where they may go. Nothing is given if it would send them elsewhere. */
    internal suspend fun secretsFor(
        connection: Connection,
        draft: Strategy,
    ): Pair<Map<String, String>, Set<String>> {
        val required = requireNotNull(draft.api).auth.secrets
        if (required.isEmpty()) return emptyMap<String, String>() to emptySet()
        val credential = credential(connection)
        val secrets = credential?.secrets.orEmpty()
        required.forEach { name ->
            if (secrets[name].isNullOrBlank()) throw MissingSecretException(name)
        }
        val given = credential?.servers.orEmpty().toSet()
        (draft.secretServers() - given).firstOrNull()?.let { throw ServerNotAllowedException(it) }
        return secrets to given
    }

    suspend fun downloader(
        connection: Connection,
        http: HttpTransport = PlatformTransport(),
    ): Downloader {
        val [secrets, servers] = secretsFor(connection, connection.strategy)
        return Downloader(connection.strategy, secrets, servers, http, clock)
    }

    /** Download against the previous responses and their connection-specific coverage. */
    suspend fun prepareDownload(
        connection: Connection,
        http: HttpTransport = PlatformTransport(),
        full: Boolean = false,
    ): PreparedDownload {
        val previous =
            database.strategiesQueries
                .downloadsForConnection(connection.id)
                .awaitAsList()
                .flatMap { database.keptResponses(it) }
        val earlier = connection.strategy.itemsByRequest(previous)
        val coverage =
            database.downloadsQueries.coverageForConnection(connection.id).awaitAsList().associate { row ->
                row.endpoint_key to Instant.fromEpochMilliseconds(checkNotNull(row.covers_until))
            }
        val downloaded = downloader(connection, http).download(coverage, earlier, full)
        return PreparedDownload(connection.read(downloaded, clock(), earlier), downloaded.errors)
    }
}

/** The connections, or only the one with [id], so that another whose strategy can't be read doesn't matter. */
suspend fun MoneyManagerDatabase.connections(id: Long? = null): List<Connection> {
    val unasked = strategiesQueries.unaskedConnections().awaitAsList().toSet()
    return strategiesQueries
        .connections()
        .awaitAsList()
        .filter { id == null || it.id == id }
        .map { row ->
            val stored = strategiesQueries.strategyByName(row.strategy_name).awaitAsOne()
            Connection(row.id, row.name, readStrategy(stored.name, stored.definition), row.id in unasked)
        }
}

/**
 * The stored download [source] of [connection], read again from the responses that were kept, with the strategy as it is
 * now. The provider isn't asked.
 */
suspend fun MoneyManagerDatabase.readStoredDownload(
    connection: Connection,
    source: Long,
    key: String,
    producedAt: Instant,
): DownloadBatch {
    // Every request is listed, also one without a response, so that each keeps its number.
    val exchanges =
        downloadsQueries.storedDownloadRequests(source).awaitAsList().map { row ->
            Exchange(
                row.request_name,
                row.method,
                row.url,
                emptyMap(),
                Instant.fromEpochMilliseconds(row.requested_at),
                row.json.orEmpty(),
                Instant.fromEpochMilliseconds(row.responded_at ?: row.requested_at),
                Json.parseToJsonElement(row.scopes).jsonObject,
                keep = row.json != null,
            )
        }
    val before =
        strategiesQueries
            .downloadsForConnection(connection.id)
            .awaitAsList()
            .filter { it < source }
            .flatMap { keptResponses(it) }
    val download = Download(exchanges, emptyMap(), emptyList())
    return connection.read(download, producedAt, connection.strategy.itemsByRequest(before), key)
}

private fun readStrategy(
    name: String,
    definition: String,
): Strategy {
    val objectWithoutName = Json.parseToJsonElement(definition) as JsonObject
    return StrategyJson.read(JsonObject(objectWithoutName + ("name" to JsonPrimitive(name))).toString())
}

class PreparedDownload(
    val batch: DownloadBatch,
    // The download caller displays provider errors.
    @Suppress("unused")
    val errors: List<String>,
)

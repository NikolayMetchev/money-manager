package com.moneymanager.apiimporter

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.builtin.builtInStrategies
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.credentialvault.StoredApiCredential
import com.moneymanager.credentialvault.VaultState
import com.moneymanager.csvimporter.ServerNotAllowedException
import com.moneymanager.csvimporter.StrategyJson
import com.moneymanager.csvimporter.secretServers
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.importengineapi.DownloadBatch
import com.moneymanager.importer.registerConnection
import com.moneymanager.importer.removeConnection
import com.moneymanager.importer.renameConnection
import com.moneymanager.importer.saveImportStrategy
import com.moneymanager.importer.setConnectionUnasked
import com.moneymanager.rest.generateScaKeyPair
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    val requiredSecrets: List<String> get() = requireNotNull(strategy.api).auth.secrets
}

/** Held while restoring, by every [Connections]: each front end part makes its own. */
private val restoring = Mutex()

/** A login's public identity lives in the ledger; its proof of identity lives in the vault. */
class Connections(
    private val database: LedgerDatabase,
    private val vault: CredentialVault,
    private val clock: () -> Instant = { Clock.System.now() },
) {
    suspend fun register(
        name: String,
        strategyName: String,
    ): Connection =
        database.transactionWithResult {
            require(name.isNotBlank())
            val stored =
                database.read.strategiesQueries
                    .strategyByName(strategyName)
                    .awaitAsOne()
            val strategy = readStrategy(stored.name, stored.definition)
            requireNotNull(strategy.api) { "This strategy does not download" }
            database.registerConnection(name, stored.id)
            val saved =
                database.read.strategiesQueries
                    .connectionByName(name.trim())
                    .awaitAsOne()
            Connection(saved.id, saved.name, strategy)
        }

    suspend fun list(): List<Connection> = database.connections()

    /** Gives [connection] another name, and its secrets with it. A name that another has is refused. */
    suspend fun rename(
        connection: Connection,
        name: String,
    ): Connection {
        // Unlocked before anything changes, so that the secrets can't be left behind.
        val secrets = hasSecrets(connection)
        if (secrets) vault.requireUnlocked("Rename ${connection.name}")
        database.renameConnection(connection.id, name)
        val renamed = connection.copy(name = name.trim())
        if (secrets && renamed.name != connection.name) {
            vault.update("Rename ${connection.name}") { bundle ->
                val strategy = connection.strategy.name
                val credential = bundle.apiCredential(strategy, connection.name) ?: return@update bundle
                val now = clock().toEpochMilliseconds()
                bundle
                    .withoutApiCredential(strategy, now, connection.name)
                    .withApiCredential(credential.copy(connectionName = renamed.name, createdAtEpochMillis = now))
            }
        }
        return renamed
    }

    /** Forgets [connection] and its secrets. What it downloaded stays, and still says where it came from. */
    suspend fun remove(connection: Connection) {
        if (hasSecrets(connection)) forgetSecrets(connection)
        database.removeConnection(connection.id)
    }

    private fun hasSecrets(connection: Connection): Boolean =
        connection.requiredSecrets.isNotEmpty() && vault.state.value !is VaultState.NoFile

    /**
     * Makes a key pair for a provider that wants its questions signed. The private half is kept as the secret; the public
     * half, which is given back, is what the provider is told.
     */
    suspend fun makeSigningKey(connection: Connection): String {
        val name =
            requireNotNull(
                connection.strategy.api
                    ?.auth
                    ?.token
                    ?.challenge
                    ?.key,
            ) { "${connection.name} signs nothing" }
        val pair = generateScaKeyPair()
        vault.update("Make a key for ${connection.name}") { bundle ->
            val old = bundle.apiCredential(connection.strategy.name, connection.name) ?: newCredential(connection)
            bundle.withApiCredential(
                old.copy(
                    secrets = old.secrets + (name to pair.privateKeyPem),
                    publicKeyPem = pair.publicKeyPem,
                    createdAtEpochMillis = clock().toEpochMilliseconds(),
                ),
            )
        }
        return pair.publicKeyPem
    }

    /** The public half of the key that was made for [connection], if one was. */
    suspend fun publicKey(connection: Connection): String? = credential(connection)?.publicKeyPem

    /** Says whether [connection]'s downloads are added without asking. */
    suspend fun setUnasked(
        connection: Connection,
        unasked: Boolean,
    ) {
        database.setConnectionUnasked(connection.id, unasked)
    }

    /**
     * Recreates the connections that an unlocked credentials file knows and this database doesn't. A strategy that came
     * with the app becomes this database's own if it isn't there yet, so that a new database needs no step first.
     */
    suspend fun restore(): List<Connection> {
        val bundle = vault.requireUnlocked("Restore API connections")
        // An unlock wakes all who wait to restore at once. They take turns, or SQLite refuses their writes as busy.
        return restoring.withLock {
            bundle.apiCredentials.mapNotNull { credential ->
                val name = credential.connectionName ?: return@mapNotNull null
                val existing =
                    database.read.strategiesQueries
                        .connectionByName(name)
                        .awaitAsOneOrNull()
                if (existing != null) return@mapNotNull null
                val strategy = downloadingStrategy(credential.strategyName) ?: return@mapNotNull null
                register(name, strategy)
            }
        }
    }

    /** The name of the strategy [name] that downloads, adding the built-in one if there is none here. Null if neither. */
    private suspend fun downloadingStrategy(name: String): String? {
        val stored =
            database.read.strategiesQueries
                .strategyByName(name)
                .awaitAsOneOrNull()
        if (stored != null) return stored.name.takeIf { readStrategy(stored.name, stored.definition).api != null }
        val builtIn = builtInStrategies.firstOrNull { it.name.equals(name, ignoreCase = true) && it.api != null } ?: return null
        val definition = Json.parseToJsonElement(StrategyJson.write(builtIn)) as JsonObject
        database.saveImportStrategy(builtIn.name, JsonObject(definition - "name").toString())
        return builtIn.name
    }

    suspend fun saveSecrets(
        connection: Connection,
        secrets: Map<String, String>,
    ) {
        require(secrets.keys.all { it in connection.requiredSecrets }) { "Supply only the secrets this strategy requires" }
        require(secrets.values.none { it.isBlank() }) { "Secrets must not be blank" }
        vault.update("Sign in to ${connection.name}") { bundle ->
            // A key that was made for it is kept, unless another is given.
            val old = bundle.apiCredential(connection.strategy.name, connection.name)
            val made = old?.takeIf { it.publicKeyPem != null }
            val key =
                connection.strategy.api
                    ?.auth
                    ?.token
                    ?.challenge
                    ?.key
            val kept = made?.secrets.orEmpty().filterKeys { it == key }
            val all = kept + secrets
            require(all.keys == connection.requiredSecrets.toSet()) { "Supply every secret this strategy requires" }
            bundle.withApiCredential(
                newCredential(connection).copy(secrets = all, publicKeyPem = made?.publicKeyPem?.takeIf { key !in secrets }),
            )
        }
    }

    private fun newCredential(connection: Connection): StoredApiCredential =
        StoredApiCredential(
            strategyName = connection.strategy.name,
            token = "",
            createdAtEpochMillis = clock().toEpochMilliseconds(),
            connectionName = connection.name,
            // Given for where the strategy that was shown sends them.
            servers = connection.strategy.secretServers().sorted(),
        )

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
        val kept =
            database.read.strategiesQueries
                .downloadsForConnection(connection.id)
                .awaitAsList()
                .map { it to database.keptResponses(it) }
        // Only what was added counts, or the next download would skip what wasn't.
        val added =
            kept.filter { [source, _] ->
                database.read.downloadsQueries
                    .downloadReading(source)
                    .awaitAsOneOrNull() != null
            }
        val earlier = connection.strategy.itemsByRequest(kept.flatMap { it.second })
        val coverage =
            database.read.downloadsQueries.coverageForConnection(connection.id).awaitAsList().associate { row ->
                row.endpoint_key to Instant.fromEpochMilliseconds(checkNotNull(row.covers_until))
            }
        val downloaded = downloader(connection, http).download(coverage, earlier, full, added.flatMap { it.second })
        return PreparedDownload(connection.read(downloaded, clock(), earlier), downloaded.errors)
    }
}

/**
 * The connections that are offered, and with [removed] also those whose downloads are all that is left of them; or only
 * the one with [id], so that another whose strategy can't be read doesn't matter.
 */
suspend fun LedgerDatabase.connections(
    removed: Boolean = false,
    id: Long? = null,
): List<Connection> {
    val unasked =
        read.strategiesQueries
            .unaskedConnections()
            .awaitAsList()
            .toSet()
    val rows =
        read.strategiesQueries
            .connections()
            .awaitAsList()
            .filter { (removed || !it.removed) && (id == null || it.id == id) }
    return rows.map { row ->
        val stored = read.strategiesQueries.strategyByName(row.strategy_name).awaitAsOne()
        Connection(row.id, row.name, readStrategy(stored.name, stored.definition), row.id in unasked)
    }
}

/**
 * The stored download [source] of [connection], read again from the responses that were kept, with the strategy as it is
 * now. The provider isn't asked.
 */
suspend fun LedgerDatabase.readStoredDownload(
    connection: Connection,
    source: Long,
    key: String,
    producedAt: Instant,
): DownloadBatch {
    // Every request is listed, also one without a response, so that each keeps its number.
    val exchanges =
        read.downloadsQueries.storedDownloadRequests(source).awaitAsList().map { row ->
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
        read.strategiesQueries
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
    val errors: List<String>,
)

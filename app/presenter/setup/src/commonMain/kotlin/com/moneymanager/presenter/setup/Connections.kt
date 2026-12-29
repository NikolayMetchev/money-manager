package com.moneymanager.presenter.setup

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.apiimporter.Connection
import com.moneymanager.apiimporter.Connections
import com.moneymanager.apiimporter.connections
import com.moneymanager.builtin.builtInStrategies
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.credentialvault.CredentialVaultLockedException
import com.moneymanager.credentialvault.VaultState
import com.moneymanager.csvimporter.StrategyJson
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.presenter.parts.Preview
import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.presenter.parts.dateText
import com.moneymanager.query.SetupQueries
import com.moneymanager.query.SourceQueries
import com.moneymanager.strategycatalog.StoredStrategy
import com.moneymanager.strategycatalog.StrategyFiles
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlin.time.Instant

data class ConnectionRow(
    val id: Long,
    val name: String,
    val strategy: String,
    /** When it was last downloaded. */
    val says: String,
    /** Why the last download failed, or null. */
    val problem: String?,
)

/** A bank or exchange that a connection can be made to, with what its strategy says of making one. */
data class ProviderChoice(
    val strategy: String,
    /** Where the key is made, or null. */
    val page: String?,
    val steps: List<String>,
    /** What the person types, each in its own field. */
    val secrets: List<String>,
    /** It signs its questions with a key that is made here. */
    val signs: Boolean,
)

data class DownloadLine(
    val source: Long,
    val says: String,
    val problem: String?,
)

data class ConnectionPage(
    val id: Long,
    val name: String,
    val provider: ProviderChoice,
    /** Newest first. */
    val downloads: List<DownloadLine>,
    val unasked: Boolean,
) {
    /** Why the last download failed, or null. */
    val problem: String? get() = downloads.firstOrNull()?.problem
}

/** The connections of Set-up (docs/v2/design/ui/setup-imports.md, "Connections"). Their secrets are in the [vault]. */
class ConnectionPages(
    private val database: LedgerDatabase,
    val vault: CredentialVault,
) {
    private val logins = Connections(database, vault)
    private val queries = SetupQueries(database)

    val vaultState: StateFlow<VaultState> get() = vault.state

    suspend fun list(): List<ConnectionRow> =
        withContext(ioDispatcher) {
            queries.connections().map { entry ->
                val last = downloads(entry.id).firstOrNull()
                ConnectionRow(
                    entry.id,
                    entry.name,
                    entry.strategy,
                    entry.lastDownload?.let { "Downloaded ${day(it)}" } ?: "Not downloaded yet",
                    last?.problem,
                )
            }
        }

    /** The banks and exchanges to choose from, those of this database first. */
    suspend fun providers(): List<ProviderChoice> =
        withContext(ioDispatcher) {
            val stored =
                StrategyFiles(database)
                    .stored()
                    .filterIsInstance<StoredStrategy.Readable>()
                    .map { it.strategy }
            val here = queries.strategies().map { it.name.lowercase() }.toSet()
            (stored + builtInStrategies.filter { it.name.lowercase() !in here })
                .filter { it.api != null }
                .map(::choice)
        }

    /** Whether there is a name for [connection] already. */
    suspend fun taken(
        name: String,
        connection: Long? = null,
    ): Boolean = database.connections().any { it.name.equals(name.trim(), ignoreCase = true) && it.id != connection }

    /**
     * Adds a connection, with [secrets] by name, and a key for signing if the provider wants one. A strategy that came
     * with the app becomes this database's own.
     */
    suspend fun add(
        name: String,
        strategy: String,
        secrets: Map<String, String>,
    ): SaveOutcome<Preview> =
        attempt {
            require(!taken(name)) { "There is a connection called ${name.trim()} already" }
            val provider = requireNotNull(providers().firstOrNull { it.strategy == strategy }) { "It isn't offered any more" }
            // Unlocked, or made, before anything is added, so that a person who cancels leaves nothing behind.
            if (provider.secrets.isNotEmpty() || provider.signs) {
                val _ = vault.requireUnlocked("Add $name")
            }
            if (queries.strategies().none { it.name.equals(strategy, ignoreCase = true) && !it.removed }) {
                val builtIn = builtInStrategies.first { it.name == strategy }
                val _ = StrategyFiles(database).add(StrategyJson.write(builtIn))
            }
            val connection = logins.register(name.trim(), strategy)
            if (provider.signs) {
                val _ = logins.makeSigningKey(connection)
            }
            if (secrets.isNotEmpty()) logins.saveSecrets(connection, secrets)
        }

    /** Null if it is gone. */
    suspend fun page(id: Long): ConnectionPage? =
        withContext(ioDispatcher) {
            val connection = database.connections().firstOrNull { it.id == id } ?: return@withContext null
            ConnectionPage(id, connection.name, choice(connection.strategy), downloads(id), connection.unasked)
        }

    suspend fun replaceSecrets(
        id: Long,
        secrets: Map<String, String>,
    ): SaveOutcome<Preview> = attempt { logins.saveSecrets(connection(id), secrets) }

    /** Makes a new key for signing. The provider has to be given its public half. */
    suspend fun makeKey(id: Long): SaveOutcome<Preview> =
        attempt {
            val _ = logins.makeSigningKey(connection(id))
        }

    /** The public half of the key, which unlocks the credentials file. Null if none was made or it stays locked. */
    suspend fun publicKey(id: Long): String? =
        try {
            logins.publicKey(connection(id))
        } catch (_: CredentialVaultLockedException) {
            null
        }

    suspend fun rename(
        id: Long,
        name: String,
    ): SaveOutcome<Preview> =
        attempt {
            val _ = logins.rename(connection(id), name)
        }

    suspend fun remove(id: Long): SaveOutcome<Preview> = attempt { logins.remove(connection(id)) }

    suspend fun setUnasked(
        id: Long,
        unasked: Boolean,
    ): SaveOutcome<Preview> = attempt { logins.setUnasked(connection(id), unasked) }

    /**
     * Makes again the connections that the credentials file knows and this database doesn't, once it is open. Null when it
     * isn't.
     */
    suspend fun restore(): Int? =
        if (vault.state.value !is VaultState.Unlocked) {
            null
        } else {
            logins.restore().size
        }

    /** Asks to unlock the file, so that [restore] can look in it. */
    suspend fun unlock(): SaveOutcome<Preview> =
        attempt {
            val _ = logins.restore()
        }

    private suspend fun connection(id: Long): Connection = database.connections().single { it.id == id }

    private suspend fun downloads(id: Long): List<DownloadLine> {
        val sources =
            database.read.strategiesQueries
                .downloadsForConnection(id)
                .awaitAsList()
        val reader = SourceQueries(database)
        return sources
            .mapNotNull { source -> reader.overview(source)?.source }
            .sortedByDescending { it.addedAt }
            .map { item ->
                DownloadLine(
                    item.id,
                    "Downloaded ${day(item.addedAt)}",
                    reader.downloadErrors(item.id).firstOrNull(),
                )
            }
    }

    private fun choice(strategy: Strategy): ProviderChoice {
        val api = checkNotNull(strategy.api)
        val key =
            api.auth.token
                ?.challenge
                ?.key
        return ProviderChoice(
            strategy.name,
            api.connect?.page,
            api.connect?.steps.orEmpty(),
            api.auth.secrets.filter { it != key },
            signs = key != null,
        )
    }

    private fun day(moment: String): String = dateText(LocalDate.parse(Instant.parse(moment).toString().substringBefore('T')))

    private suspend fun attempt(work: suspend () -> Unit): SaveOutcome<Preview> =
        withContext(ioDispatcher) {
            try {
                work()
                SaveOutcome.Saved()
            } catch (_: CredentialVaultLockedException) {
                SaveOutcome.Refused("The credentials file stays locked, so nothing was changed")
            } catch (refused: IllegalArgumentException) {
                SaveOutcome.Refused(refused.message.orEmpty())
            }
        }
}

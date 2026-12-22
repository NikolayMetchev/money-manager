package com.moneymanager.screens.cli

import com.github.ajalt.clikt.command.SuspendingCliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.requireObject
import com.moneymanager.core.queries.StatusQueries
import com.moneymanager.credentialvault.CredentialVaultImpl
import com.moneymanager.credentialvault.FileVaultStorage
import com.moneymanager.credentialvault.VaultState
import com.moneymanager.credentialvault.vaultPathBesideDatabaseFile
import com.moneymanager.localsettings.LocalSettings
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.serialization.Serializable

@Serializable
internal data class StatusJson(
    val version: String,
    val database: String,
    val sizeBytes: Long,
    val setUp: Boolean,
    val counts: CountsJson,
    val credentials: CredentialsJson,
)

@Serializable
internal data class CountsJson(
    val accounts: Long,
    val people: Long,
    val assets: Long,
    val transactions: Long,
    val sources: Long,
    val strategies: Long,
    val connections: Long,
    val folders: Long,
)

/** The password-protected credentials file, as far as it shows without the password. */
@Serializable
internal data class CredentialsJson(
    /** `none` or `locked`. */
    val state: String,
    val path: String,
)

internal class StatusCommand(
    private val settings: () -> LocalSettings,
) : SuspendingCliktCommand(name = "status") {
    private val runtime by requireObject<CliRuntime>()

    override fun help(context: Context): String = "Show the open database, how much it holds and the credentials file"

    override suspend fun run() {
        val status =
            runtime.database.use { ledger ->
                val held = StatusQueries(ledger.database).status()
                val counts = held.counts
                StatusJson(
                    version = runtime.version,
                    database = ledger.location,
                    sizeBytes = SystemFileSystem.metadataOrNull(Path(ledger.location))?.size ?: 0,
                    setUp = held.setUp,
                    counts =
                        CountsJson(
                            counts.accounts,
                            counts.people,
                            counts.assets,
                            counts.transactions,
                            counts.sources,
                            counts.strategies,
                            counts.connections,
                            counts.folders,
                        ),
                    credentials = credentials(ledger.location),
                )
            }
        runtime.output.emit(status, StatusJson.serializer()) { it.toTable() }
    }

    private fun credentials(database: String): CredentialsJson {
        val vault = CredentialVaultImpl(FileVaultStorage(), ::vaultPathBesideDatabaseFile, settings())
        vault.bindToDatabase(database)
        return when (val state = vault.state.value) {
            is VaultState.NoFile -> CredentialsJson("none", state.path)
            is VaultState.Locked -> CredentialsJson("locked", state.path)
            VaultState.Unbound, is VaultState.Unlocked -> error("A vault that was only looked at is $state")
        }
    }
}

private fun StatusJson.toTable() =
    keyValueTable(
        listOf(
            "Version" to version,
            "Database" to database,
            "Size" to "$sizeBytes bytes",
            "Set up" to if (setUp) "yes" else "no",
            "Accounts" to counts.accounts.toString(),
            "People" to counts.people.toString(),
            "Assets" to counts.assets.toString(),
            "Transactions" to counts.transactions.toString(),
            "Sources" to counts.sources.toString(),
            "Strategies" to counts.strategies.toString(),
            "Connections" to counts.connections.toString(),
            "Import folders" to counts.folders.toString(),
            "Credentials file" to (if (credentials.state == "none") "none yet" else "locked") + " (${credentials.path})",
        ),
    )

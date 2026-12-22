package com.moneymanager.screens.cli

import com.github.ajalt.clikt.command.SuspendingCliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.requireObject
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.option
import com.moneymanager.core.queries.StatusQueries
import com.moneymanager.credentialvault.CredentialVaultImpl
import com.moneymanager.credentialvault.FileVaultStorage
import com.moneymanager.credentialvault.VaultState
import com.moneymanager.credentialvault.vaultPathBesideDatabaseFile
import com.moneymanager.localsettings.LocalSettings
import kotlinx.coroutines.flow.first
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
    val cloud: CloudStateJson?,
)

/** What this device knows about the copy in the cloud. */
@Serializable
internal data class CloudStateJson(
    val name: String,
    val provider: String,
    /** There are changes here since the last upload or download. */
    val changed: Boolean,
    /** A newer copy was seen in the cloud, so nothing can be changed here. */
    val newerInCloud: Boolean,
    /** `same`, `upload`, `download` or `bothChanged`; null when the cloud wasn't asked. */
    val standing: String?,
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
    private val check by option("--check", help = "Compare with the copy in the cloud, which needs no password of it").flag()

    override fun help(context: Context): String = "Show the open database, how much it holds and the credentials file"

    override suspend fun run() {
        val status =
            runtime.database.session { session ->
                val ledger = session.ledger
                if (check) {
                    session.requireBinding()
                    session.cloud.check(ledger)
                }
                val binding = session.cloud.binding(ledger.location)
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
                    cloud =
                        binding?.let {
                            CloudStateJson(
                                it.name,
                                it.account.providerId,
                                changed = ledger.mark() != it.syncedMark,
                                newerInCloud = it.behind,
                                standing =
                                    session.cloud
                                        .status(session.databases)
                                        .first()
                                        ?.comparison
                                        ?.standing
                                        ?.json,
                            )
                        },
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
        ) + listOfNotNull(cloud?.let { "Cloud copy" to it.toText() }),
    )

private fun CloudStateJson.toText() =
    listOfNotNull(
        "$name ($provider)",
        "changed here".takeIf { changed },
        "newer in the cloud".takeIf { newerInCloud },
        standing,
    ).joinToString(", ")

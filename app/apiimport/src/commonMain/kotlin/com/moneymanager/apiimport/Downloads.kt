package com.moneymanager.apiimport

import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.apiimporter.Connection
import com.moneymanager.apiimporter.Connections
import com.moneymanager.apiimporter.HttpTransport
import com.moneymanager.apiimporter.MissingSecretException
import com.moneymanager.apiimporter.PreparedDownload
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.credentialvault.CredentialVaultLockedException
import com.moneymanager.credentialvault.VaultState
import com.moneymanager.credentialvault.bundleOrNull
import com.moneymanager.csvimporter.FolderScan
import com.moneymanager.csvimporter.ServerNotAllowedException
import com.moneymanager.csvimporter.serverOf
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.importdirectory.Adding
import com.moneymanager.importdirectory.Attention
import com.moneymanager.importdirectory.AttentionKind
import com.moneymanager.importdirectory.DownloadOutcome
import com.moneymanager.importdirectory.ImportRun
import com.moneymanager.importdirectory.Origin
import com.moneymanager.importdirectory.PreparedConnection
import com.moneymanager.importdirectory.RunStatus
import com.moneymanager.importdirectory.ServerAgreement
import com.moneymanager.importdirectory.nothing
import com.moneymanager.importer.keep
import com.moneymanager.strategycatalog.StoredStrategy
import com.moneymanager.strategycatalog.StrategyFiles
import com.moneymanager.tasks.TaskScope
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Downloads each connection and reads what came, one after the other, saving none of it. [strategies] limits it to those
 * strategies' connections, and is all of them when empty. Connections that the credentials file knows and this database
 * doesn't are made first. One that fails never stops the rest, and no message has a secret in it.
 */
suspend fun ImportRun.prepareDownloads(
    scope: TaskScope,
    vault: CredentialVault,
    http: HttpTransport,
    strategies: Set<String>,
    full: Boolean,
    clock: () -> Instant = { Clock.System.now() },
    /** With these, only they are downloaded. */
    only: Set<String> = emptySet(),
): Adding {
    var adding = nothing()
    val apis =
        StrategyFiles(database)
            .stored()
            .filterIsInstance<StoredStrategy.Readable>()
            .filter { it.strategy.api != null }
            .map { it.name }
    if (apis.isEmpty()) return adding
    val connections = Connections(database, vault, clock)
    // Without a file there is nothing to restore, and asking for one would offer to make an empty one.
    val locked =
        vault.state.value !is VaultState.NoFile &&
            runCatchingCancellable { connections.restore() }
                .fold({ false }) { it is CredentialVaultLockedException || throw it }
    val wanted =
        connections
            .list()
            .filter { strategies.isEmpty() || it.strategy.name in strategies }
            .filter { only.isEmpty() || it.name in only }
    // One that needs its secrets says so itself.
    if (locked && wanted.none { it.requiredSecrets.isNotEmpty() }) {
        adding +=
            Adding(
                nothing().found,
                attention =
                    listOf(
                        Attention(
                            AttentionKind.CONNECTION,
                            "credentials file",
                            "It is locked, so connections that only it knows weren't downloaded",
                        ),
                    ),
            )
    }
    for ([index, connection] in wanted.withIndex()) {
        scope.report("Connection ${index + 1} of ${wanted.size}", index.toFloat() / wanted.size)
        adding += prepareOne(scope, connections, connection, vault, http, full, locked, clock)
    }
    return adding
}

internal suspend fun ImportRun.prepareOne(
    scope: TaskScope,
    connections: Connections,
    connection: Connection,
    vault: CredentialVault,
    http: HttpTransport,
    full: Boolean,
    vaultLocked: Boolean,
    clock: () -> Instant,
): Adding {
    val name = connection.name
    val strategy = connection.strategy.name

    fun outcome(
        status: RunStatus,
        kind: AttentionKind,
        reason: String,
    ) = Adding(
        nothing().found,
        downloadOutcomes = listOf(DownloadOutcome(name, strategy, status)),
        attention = listOf(Attention(kind, name, reason)),
    )

    fun held(reason: String) = outcome(RunStatus.HELD, AttentionKind.CONNECTION, reason)

    // Kept, so that To do can ask about it when the report is gone.
    suspend fun keepProblem(message: String?) {
        val before =
            database.read.strategiesQueries
                .connectionProblem(connection.id)
                .awaitAsOneOrNull()
        if (message == before) return
        database.transaction {
            if (message == null) {
                database.write.strategiesQueries.clearConnectionProblem(connection.id)
            } else {
                database.write.strategiesQueries.saveConnectionProblem(connection.id, clock().toString(), message)
            }
            database.write.ledgerQueries.renewMark()
        }
    }
    if (connection.requiredSecrets.isNotEmpty()) {
        if (vaultLocked) return held("The credentials file is locked")
        if (vault.state.value is VaultState.NoFile) {
            val reason = "It has no secrets: there is no credentials file yet"
            keepProblem(reason)
            return held(reason)
        }
    }

    // What a server or a library says may quote the request, so anything secret is taken out.
    fun clean(text: String): String {
        val secrets =
            vault
                .bundleOrNull()
                ?.apiCredential(strategy, name)
                ?.secrets
                .orEmpty()
                .values
                .filter { it.isNotEmpty() && it in text }
        if (secrets.any { it.length < MINIMUM_SECRET }) return "It failed, and why isn't shown as it may have a secret in it"
        return secrets.sortedByDescending { it.length }.fold(text) { result, secret -> result.replace(secret, "***") }
    }
    var adding = nothing()
    runCatchingCancellable {
        scope.child("connection:${connection.id}", name, "Downloading") {
            // The task logs what it fails with, so the message is cleaned before it leaves.
            val prepared =
                runCatchingCancellable { connections.prepareDownload(connection, http, full) }.getOrElse { failed ->
                    throw when (failed) {
                        is MissingSecretException, is ServerNotAllowedException, is CredentialVaultLockedException -> failed
                        else -> DownloadFailed(clean(failed.message ?: "The download failed"))
                    }
                }
            val downloaded = downloaded(connection, prepared, clock(), ::clean)
            val errors = downloaded.downloads.flatMap { it.errors }
            keepProblem(errors.joinToString("; ").ifBlank { null })
            // Kept before the report, so that it isn't lost if it isn't added.
            database.keep(downloads = downloaded.found.downloads)
            adding = downloaded
            "${prepared.batch.batch.records.size} read"
        }
    }.onFailure { failed ->
        adding =
            when (failed) {
                is MissingSecretException -> {
                    val reason = clean(failed.message ?: "A secret is missing")
                    keepProblem(reason)
                    held(reason)
                }

                is ServerNotAllowedException -> {
                    // All that would need agreeing to, not only the first; one that can't be read for sure never can be.
                    val servers =
                        (connections.serversToAgree(connection) + failed.server).filter { serverOf(it) == it }.toSet()
                    val asked = listOfNotNull(ServerAgreement(name, strategy, servers, full).takeIf { servers.isNotEmpty() })
                    val reason = clean(failed.message ?: "Its secrets weren't given for that server")
                    keepProblem(reason)
                    held(reason).asking(asked)
                }

                is CredentialVaultLockedException -> {
                    held("The credentials file is locked")
                }

                else -> {
                    val reason = clean(failed.message ?: "The download failed")
                    keepProblem(reason)
                    outcome(RunStatus.FAILED, AttentionKind.FAILED, reason)
                }
            }
    }
    return adding
}

private fun ImportRun.downloaded(
    connection: Connection,
    prepared: PreparedDownload,
    time: Instant,
    clean: (String) -> String,
): Adding {
    val source = prepared.batch.batch.source
    val page =
        connection.strategy.api
            ?.connect
            ?.page
    val errors = prepared.errors.map { clean(it) + page?.let { url -> " (sign in again at $url)" }.orEmpty() }
    return Adding(
        FolderScan.of(database, ChangeStamp(time, device), downloads = listOf(prepared.batch.copy(errors = errors))),
        mapOf(source to Origin(connection.strategy.name, connection.name)),
        unasked = if (connection.unasked) setOf(source) else emptySet(),
        downloads =
            listOf(
                PreparedConnection(
                    connection.name,
                    connection.strategy.name,
                    source,
                    errors,
                ),
            ),
    )
}

private class DownloadFailed(
    message: String,
) : Exception(message)

// Taking a shorter one out would blank parts of ordinary words, and show what it is.
private const val MINIMUM_SECRET = 6

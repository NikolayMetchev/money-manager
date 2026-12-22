package com.moneymanager.core.imports

import com.moneymanager.core.engine.ImportReport
import com.moneymanager.core.engine.ImportRequest
import com.moneymanager.core.engine.RequestStatus
import com.moneymanager.core.engine.applyRequest
import com.moneymanager.core.model.ChangeStamp
import com.moneymanager.core.strategy.Connection
import com.moneymanager.core.strategy.Connections
import com.moneymanager.core.strategy.HttpTransport
import com.moneymanager.core.strategy.MissingSecretException
import com.moneymanager.core.strategy.PreparedDownload
import com.moneymanager.core.strategy.ServerNotAllowedException
import com.moneymanager.core.strategy.StoredStrategy
import com.moneymanager.core.strategy.StrategyFiles
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.credentialvault.CredentialVaultLockedException
import com.moneymanager.credentialvault.VaultState
import com.moneymanager.credentialvault.bundleOrNull
import com.moneymanager.tasks.TaskScope
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Downloads each connection and reads what came, one after the other. [strategies] limits it to those strategies'
 * connections, and is all of them when empty. Connections that the credentials file knows and this database doesn't are
 * made first. One that fails never stops the rest, and no message has a secret in it.
 */
suspend fun ImportRun.download(
    scope: TaskScope,
    vault: CredentialVault,
    http: HttpTransport,
    strategies: Set<String>,
    full: Boolean,
    clock: () -> Instant = { Clock.System.now() },
) {
    val apis =
        StrategyFiles(database)
            .stored()
            .filterIsInstance<StoredStrategy.Readable>()
            .filter { it.strategy.api != null }
            .map { it.name }
    if (apis.isEmpty()) return
    val connections = Connections(database, vault, clock)
    // Without a file there is nothing to restore, and asking for one would offer to make an empty one.
    val locked =
        vault.state.value !is VaultState.NoFile &&
            runCatchingCancellable { connections.restore() }
                .fold({ false }) { it is CredentialVaultLockedException || throw it }
    val wanted = connections.list().filter { strategies.isEmpty() || it.strategy.name in strategies }
    // One that needs its secrets says so itself.
    if (locked && wanted.none { it.requiredSecrets.isNotEmpty() }) {
        needs(AttentionKind.CONNECTION, "credentials file", "It is locked, so connections that only it knows weren't downloaded")
    }
    for ([index, connection] in wanted.withIndex()) {
        scope.report("Connection ${index + 1} of ${wanted.size}", index.toFloat() / wanted.size)
        downloadOne(scope, connections, connection, vault, http, full, locked, clock)
    }
}

private suspend fun ImportRun.downloadOne(
    scope: TaskScope,
    connections: Connections,
    connection: Connection,
    vault: CredentialVault,
    http: HttpTransport,
    full: Boolean,
    vaultLocked: Boolean,
    clock: () -> Instant,
) {
    val name = connection.name
    val strategy = connection.strategy.name

    fun held(reason: String) {
        downloads += DownloadOutcome(name, strategy, RunStatus.HELD)
        needs(AttentionKind.CONNECTION, name, reason)
    }
    if (connection.requiredSecrets.isNotEmpty()) {
        if (vaultLocked) return held("The credentials file is locked")
        if (vault.state.value is VaultState.NoFile) return held("It has no secrets: there is no credentials file yet")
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
            report("Reading")
            val saved = database.applyRequest(ImportRequest(time = ChangeStamp(clock(), device), downloads = listOf(prepared.batch)))
            check(saved.status == RequestStatus.SAVED) { problemsOf(saved) ?: "It was refused" }
            read(connection, prepared, saved, ::clean)
        }
    }.onFailure { failed ->
        when (failed) {
            is MissingSecretException -> {
                held(clean(failed.message ?: "A secret is missing"))
            }

            is ServerNotAllowedException -> {
                held(clean(failed.message ?: "Its secrets weren't given for that server"))
            }

            is CredentialVaultLockedException -> {
                held("The credentials file is locked")
            }

            else -> {
                downloads += DownloadOutcome(name, strategy, RunStatus.FAILED)
                needs(AttentionKind.FAILED, name, clean(failed.message ?: "The download failed"))
            }
        }
    }
}

private fun ImportRun.read(
    connection: Connection,
    prepared: PreparedDownload,
    saved: ImportReport,
    clean: (String) -> String,
): String {
    val name = connection.name
    saved(saved)
    val source = saved.sources.firstOrNull { it.source == prepared.batch.batch.source }
    val status = if (prepared.errors.isEmpty()) RunStatus.ADDED else RunStatus.FAILED
    downloads += DownloadOutcome(name, connection.strategy.name, status, source?.new ?: 0)
    if ((source?.unreadRows ?: 0) > 0) {
        needs(AttentionKind.UNREAD, name, "${source?.unreadRows} item(s) couldn't be read")
    }
    val page =
        connection.strategy.api
            ?.connect
            ?.page
    prepared.errors.forEach {
        needs(AttentionKind.CONNECTION, name, clean(it) + page?.let { url -> " (sign in again at $url)" }.orEmpty())
    }
    return "${source?.new ?: 0} new"
}

private class DownloadFailed(
    message: String,
) : Exception(message)

// Taking a shorter one out would blank parts of ordinary words, and show what it is.
private const val MINIMUM_SECRET = 6

package com.moneymanager.cli

import co.touchlab.kermit.Logger
import com.github.ajalt.clikt.command.SuspendingCliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.requireObject
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.option
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.credentialvault.CredentialVaultLockedException
import com.moneymanager.credentialvault.VaultState
import com.moneymanager.remotestorage.sync.ChangesNotInCloud
import com.moneymanager.remotestorage.sync.CloudCopy
import com.moneymanager.remotestorage.sync.SeveralCloudCopies
import com.moneymanager.remotestorage.sync.Standing
import com.moneymanager.remotestorage.sync.UploadResult
import kotlinx.serialization.Serializable

private val logger = Logger.withTag("CloudCommands")

/** How the database and its copy in the cloud stand, after `download` or `upload`. */
@Serializable
internal data class CloudResultJson(
    val database: String,
    val name: String,
    val standing: String,
    /** False when there was nothing to do. */
    val moved: Boolean,
    /** The databases on this device that now hold what was given up. */
    val setAside: List<String> = emptyList(),
)

@Serializable
internal data class UnlockJson(
    /** `unlocked`, or `none` when there is no such thing. */
    val credentials: String,
    val cloud: String,
)

internal val Standing.json: String
    get() =
        when (this) {
            Standing.SAME -> "same"
            Standing.UPLOAD -> "upload"
            Standing.DOWNLOAD -> "download"
            Standing.BOTH_CHANGED -> "bothChanged"
        }

private fun cloudRows(
    result: CloudResultJson,
    did: String,
): List<Pair<String, String>> =
    listOf("Database" to result.database, "Cloud copy" to result.name, did to if (result.moved) "yes" else "no") +
        result.setAside.map { "Set aside as" to it }

internal class DownloadCommand : SuspendingCliktCommand(name = "download") {
    private val runtime by requireObject<CliRuntime>()
    private val discard by option("--discard-changes", help = "Set aside the changes here that are not in the cloud").flag()
    private val copy by option("--copy", metavar = "MARK", help = "Which copy, when the cloud holds several")

    override fun help(context: Context): String = "Replace the database here by its copy in the cloud"

    override suspend fun run() {
        val result =
            runtime.database.session(replacing = true, copy = copy) { session ->
                val binding = session.requireBinding()
                session.unlockCloud()
                val before = session.ledger.mark()
                var setAside: String? = null
                // Opening it has fetched it already when it wasn't here.
                if (!session.restored) {
                    val wanted =
                        copy?.let { mark ->
                            session.cloud
                                .check(session.ledger)
                                .copies
                                .marked(mark)
                        }
                    setAside = runtime.download(session, wanted, discard)
                }
                // The other copies are still there after one was chosen.
                val standing = if (copy == null) Standing.SAME else session.cloud.check(session.ledger).standing
                val moved = session.restored || session.ledger.mark() != before
                CloudResultJson(session.ledger.location, binding.name, standing.json, moved, listOfNotNull(setAside))
            }
        runtime.output.emit(result, CloudResultJson.serializer()) {
            keyValueTable(cloudRows(it, "Downloaded"))
        }
        if (result.standing != Standing.SAME.json) {
            needsAttention("The cloud still has the other copy: `mm upload --replace-cloud` keeps only this one.")
        }
    }

    private suspend fun CliRuntime.download(
        session: CliSession,
        wanted: CloudCopy?,
        discard: Boolean,
    ): String? {
        val first = runCatchingCancellable { session.cloud.download(session.databases, wanted, discard) }
        val result =
            if (first.exceptionOrNull() is ChangesNotInCloud && loseChanges()) {
                runCatchingCancellable { session.cloud.download(session.databases, wanted, discardChanges = true) }
            } else {
                first
            }
        when (val failure = result.exceptionOrNull()) {
            null -> {
                return result.getOrThrow().setAside
            }

            is ChangesNotInCloud -> {
                needsAttention(
                    "This device has changes that are not in the cloud. `--discard-changes` loses them; " +
                        "`mm upload --replace-cloud` keeps them instead.",
                )
            }

            is SeveralCloudCopies -> {
                chooseCopy(failure.copies)
            }

            else -> {
                throw failure
            }
        }
    }

    private suspend fun CliRuntime.loseChanges(): Boolean =
        console.interactive && console.confirm("Set aside the changes here that are not in the cloud", default = false)
}

internal class UploadCommand : SuspendingCliktCommand(name = "upload") {
    private val runtime by requireObject<CliRuntime>()
    private val replace by option("--replace-cloud", help = "Write over a copy in the cloud that this device never saw").flag()

    override fun help(context: Context): String = "Upload the database to its copy in the cloud"

    override suspend fun run() {
        val result =
            runtime.database.session { session ->
                val binding = session.requireBinding()
                session.unlockCloud()
                val replacing =
                    if (replace) {
                        session.cloud
                            .check(session.ledger)
                            .copies
                            .map { it.mark }
                            .toSet()
                    } else {
                        emptySet()
                    }
                when (val uploaded = session.cloud.upload(session.ledger, replacing)) {
                    is UploadResult.Refused -> {
                        needsAttention(
                            "The cloud has a copy that this device never saw, so nothing was uploaded. " +
                                "`mm download` takes it; `--replace-cloud` writes over it.",
                        )
                    }

                    is UploadResult.Uploaded -> {
                        CloudResultJson(
                            session.ledger.location,
                            binding.name,
                            uploaded.after.standing.json,
                            moved = true,
                            uploaded.setAside,
                        )
                    }

                    UploadResult.AlreadyThere -> {
                        CloudResultJson(session.ledger.location, binding.name, Standing.SAME.json, moved = false)
                    }
                }
            }
        runtime.output.emit(result, CloudResultJson.serializer()) {
            keyValueTable(cloudRows(it, "Uploaded"))
        }
        if (result.standing != Standing.SAME.json) {
            needsAttention("Another device uploaded at the same time: run `mm download` and choose.")
        }
    }
}

internal class UnlockCommand : SuspendingCliktCommand(name = "unlock") {
    private val runtime by requireObject<CliRuntime>()

    override fun help(context: Context): String =
        """
        Check the passwords of the credentials file and of the cloud copy, and create a credentials file if there is none.

        Nothing is kept: every command takes the password again, from the environment, stdin or a prompt.
        """.trimIndent()

    override suspend fun run() {
        val result =
            runtime.database.session { session ->
                // Without a person no file is offered, so there is nothing to check.
                val credentials =
                    if (session.vault.state.value is VaultState.NoFile && !runtime.console.interactive) {
                        "none"
                    } else {
                        try {
                            session.vault.requireUnlocked("Checking the password")
                            "unlocked"
                        } catch (locked: CredentialVaultLockedException) {
                            if (session.vault.state.value !is VaultState.NoFile) {
                                logger.i(locked) { "Not unlocked" }
                                needsAttention("The credentials file stays locked")
                            }
                            "none"
                        }
                    }
                val cloud =
                    if (session.cloud.binding(session.ledger.location) == null) {
                        "none"
                    } else {
                        session.unlockCloud()
                        "unlocked"
                    }
                UnlockJson(credentials, cloud)
            }
        runtime.output.emit(result, UnlockJson.serializer()) {
            keyValueTable(listOf("Credentials file" to it.credentials, "Cloud copy" to it.cloud))
        }
    }
}

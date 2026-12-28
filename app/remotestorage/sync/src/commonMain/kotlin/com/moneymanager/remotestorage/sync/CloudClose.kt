package com.moneymanager.remotestorage.sync

import com.moneymanager.archive.ArchiveDecryptionException
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.session.Databases
import com.moneymanager.tasks.Progress
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/** How long closing waits to hear from the cloud before it goes on as when the cloud can't be reached. */
private val PATIENCE = 5.seconds

/** What there is to ask before a database with a copy in the cloud is closed. */
data class CloseQuestion(
    val name: String,
    /** Null when the cloud couldn't be reached. */
    val comparison: Comparison?,
    /** There are changes here since the last upload or download, so uploading is what to offer. */
    val changed: Boolean,
    val needsPassword: Boolean,
)

/** What the person chose. */
data class CloseChoice(
    val upload: Boolean,
    val keepLocal: Boolean,
    val password: String? = null,
    /** The marks of the copies in the cloud that the person was shown and chose to write over. */
    val replacing: Set<String> = emptySet(),
    /** The person said to delete the database here even though the cloud doesn't have its changes. */
    val discardChanges: Boolean = false,
)

enum class CloseProblem {
    PASSWORD_NEEDED,
    WRONG_PASSWORD,

    /** The cloud couldn't be reached, or refused. */
    CLOUD_UNAVAILABLE,

    /** The cloud holds a copy that this device never saw. */
    CHANGED_IN_CLOUD,

    /** The database was to be deleted here, and the cloud doesn't have it as it is. */
    NOT_IN_CLOUD,
}

/** The database is closed. A [problem] says why something that was chosen wasn't done. */
data class CloseResult(
    val uploaded: Boolean,
    val keptLocal: Boolean,
    val problem: CloseProblem? = null,
)

/** Null when the open database has no copy in the cloud, and simply closes. */
suspend fun CloudDatabases.closeQuestion(databases: Databases): CloseQuestion? {
    val ledger = databases.current.value ?: return null
    val binding = binding(ledger.location) ?: return null
    // Closing asks nothing but what the person is shown, so it opens no browser.
    // The window is waiting to close, so a cloud that is slow to answer isn't waited for.
    val state = withTimeoutOrNull(PATIENCE) { look(ledger) }
    val comparison = state?.takeIf { it.trouble == null }?.comparison
    return CloseQuestion(
        name = binding.name,
        comparison = comparison,
        changed = ledger.mark() != binding.syncedMark,
        needsPassword = !isUnlocked(ledger.location),
    )
}

/**
 * Does what was chosen and closes the database. It is closed whatever goes wrong with the cloud, and it is then kept here.
 * The database is only deleted when the cloud has it as it is now, or when the person said to lose what only it has, and
 * never when the cloud has no copy of it at all.
 */
suspend fun CloudDatabases.close(
    databases: Databases,
    choice: CloseChoice,
    onProgress: (Progress) -> Unit = {},
): CloseResult {
    val ledger = databases.current.value
    val binding = ledger?.let { binding(it.location) }
    if (ledger == null || binding == null) {
        databases.close()
        return CloseResult(uploaded = false, keptLocal = true)
    }
    var uploaded = false
    var problem: CloseProblem? = null
    if (choice.upload) {
        runCatchingCancellable {
            choice.password?.let { unlock(ledger.location, it) }
            upload(ledger, choice.replacing, onProgress)
        }.onSuccess { result ->
            uploaded = result is UploadResult.Uploaded
            val refused = result is UploadResult.Refused
            val collided = result is UploadResult.Uploaded && result.after.standing.locksWrites
            if (refused || collided) problem = CloseProblem.CHANGED_IN_CLOUD
        }.onFailure {
            problem =
                when (it) {
                    is ArchiveDecryptionException -> CloseProblem.WRONG_PASSWORD
                    is CloudPasswordNeeded -> CloseProblem.PASSWORD_NEEDED
                    else -> CloseProblem.CLOUD_UNAVAILABLE
                }
        }
    }
    // Nothing may be written after the mark is read, or it could be deleted without being in the cloud.
    ledger.lockWrites("The database is being closed.")
    val mark = ledger.mark()
    databases.close()
    if (choice.keepLocal) return CloseResult(uploaded, keptLocal = true, problem = problem)
    onProgress(Progress("Checking the copy in the cloud"))
    val inCloud = runCatchingCancellable { marksInCloud(binding) }.getOrNull()
    if (inCloud == null) return CloseResult(uploaded, keptLocal = true, problem = problem ?: CloseProblem.CLOUD_UNAVAILABLE)
    val safe = inCloud == listOf(mark) || (choice.discardChanges && inCloud.isNotEmpty())
    if (!safe) return CloseResult(uploaded, keptLocal = true, problem = problem ?: CloseProblem.NOT_IN_CLOUD)
    // Another program may have saved to it since, which this one's lock doesn't stop.
    if (hasChangedSince(ledger.location, mark)) {
        return CloseResult(uploaded, keptLocal = true, problem = problem ?: CloseProblem.NOT_IN_CLOUD)
    }
    deleteLocal(ledger.location)
    return CloseResult(uploaded, keptLocal = false, problem = problem)
}

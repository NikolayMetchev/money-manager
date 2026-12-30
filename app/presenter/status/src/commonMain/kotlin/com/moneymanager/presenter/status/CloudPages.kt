package com.moneymanager.presenter.status

import com.moneymanager.archive.ArchiveCodec
import com.moneymanager.archive.ArchiveDecryptionException
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.database.Ledger
import com.moneymanager.presenter.core.DeviceMemory
import com.moneymanager.presenter.parts.dateText
import com.moneymanager.presenter.parts.sizeText
import com.moneymanager.presenter.parts.timeText
import com.moneymanager.query.HistoryQueries
import com.moneymanager.remotestorage.sync.ChangesNotInCloud
import com.moneymanager.remotestorage.sync.CloseChoice
import com.moneymanager.remotestorage.sync.CloseProblem
import com.moneymanager.remotestorage.sync.CloseQuestion
import com.moneymanager.remotestorage.sync.CloudAccount
import com.moneymanager.remotestorage.sync.CloudCopy
import com.moneymanager.remotestorage.sync.CloudDatabases
import com.moneymanager.remotestorage.sync.CloudState
import com.moneymanager.remotestorage.sync.CloudTrouble
import com.moneymanager.remotestorage.sync.Standing
import com.moneymanager.remotestorage.sync.UploadResult
import com.moneymanager.remotestorage.sync.close
import com.moneymanager.remotestorage.sync.closeQuestion
import com.moneymanager.session.Databases
import com.moneymanager.tasks.Progress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** How many changes made here are listed, before the rest are counted. */
private const val CHANGES_SHOWN = 5

/** One copy in the cloud, told apart from the others by when and from which device it was uploaded. */
data class CopyLine(
    val copy: CloudCopy,
    val says: String,
)

/** The choice between this device's copy and the cloud's (docs/v2/design/ui/wizard.md, "Two copies that differ"). */
data class TwoCopies(
    /** When the two last agreed, such as "2 July". Null if they never did. */
    val since: String?,
    val cloud: List<CopyLine>,
    /** What was done here since, a line for each change. Empty when this device has nothing that the cloud lacks. */
    val here: List<String>,
    val changedHere: Boolean,
    /** This device's copy is one of the two, so keeping it is offered. */
    val canKeepHere: Boolean,
    val needsPassword: Boolean,
)

/** What a try at the cloud came to. */
sealed interface CloudDone {
    data object Done : CloudDone

    /** The password didn't open the copy, and nothing changed. */
    data object WrongPassword : CloudDone

    /** It turned out to need a choice between the copies. */
    data object Choose : CloudDone

    data class Failed(
        val says: String,
    ) : CloudDone
}

/** The pages of the copy in the cloud: the word beside the database's name, the lock, the choice and closing. */
class CloudPages(
    private val databases: Databases,
    private val cloud: CloudDatabases,
    private val memory: DeviceMemory,
    /** Outlives the pages: a download replaces the database under them, and must not be cut short by that. */
    private val scope: CoroutineScope,
    /** Asked before the database is replaced under what is being saved. False leaves it as it is. */
    private val beforeReplacing: suspend () -> Boolean = { true },
) {
    /** How the open database and its copy stand, again whenever that changes. Null when it has no copy. */
    fun status(): Flow<CloudState?> = cloud.status(databases)

    val compressionLevels: IntRange = ArchiveCodec.MIN_COMPRESSION_LEVEL..ArchiveCodec.MAX_COMPRESSION_LEVEL

    var compressionLevel: Int
        get() = cloud.compressionLevel
        set(value) {
            cloud.compressionLevel = value
        }

    private val ledger: Ledger? get() = databases.current.value

    fun needsPassword(): Boolean = ledger?.let { !cloud.isUnlocked(it.location) } ?: false

    /** Looks without asking anyone anything. */
    suspend fun look(): CloudState? = ledger?.takeIf { cloud.binding(it.location) != null }?.let { cloud.look(it) }

    /**
     * Looks, signing in if need be, which may ask for the credentials file's password or open a browser. Null when it
     * worked, and otherwise why it didn't.
     */
    suspend fun check(): String? {
        val ledger = ledger ?: return null
        return runCatchingCancellable {
            if (cloud.look(ledger).trouble == CloudTrouble.SIGN_IN_AGAIN) cloud.signInAgain(ledger.location)
            cloud.check(ledger)
        }.exceptionOrNull()?.let(::words)
    }

    suspend fun upload(
        password: String? = null,
        onProgress: (Progress) -> Unit = {},
    ): CloudDone {
        val ledger = ledger ?: return CloudDone.Done
        return attempt {
            password?.let { cloud.unlock(ledger.location, it) }
            if (cloud.upload(ledger, onProgress = onProgress) is UploadResult.Refused) CloudDone.Choose else CloudDone.Done
        }
    }

    /** Takes the only copy in the cloud, when nothing here would be lost. */
    suspend fun download(
        password: String? = null,
        onProgress: (Progress) -> Unit = {},
    ): CloudDone {
        val ledger = ledger ?: return CloudDone.Done
        return attempt {
            password?.let { cloud.unlock(ledger.location, it) }
            if (!beforeReplacing()) return@attempt CloudDone.Done
            val _ = cloud.download(databases, onProgress = onProgress)
            CloudDone.Done
        }
    }

    /** Signs in if need be to see the copies, and says what there is to choose between. */
    suspend fun twoCopies(): TwoCopies? {
        val ledger = ledger ?: return null
        val binding = cloud.binding(ledger.location) ?: return null
        val comparison = cloud.check(ledger)
        val agreed = binding.agreed
        val changes =
            if (ledger.mark() == binding.syncedMark) {
                emptyList()
            } else {
                HistoryQueries(ledger.database)
                    .changes(CHANGES_SHOWN + 1, after = agreed?.change ?: 0)
                    .map { change ->
                        val what =
                            change.sourceNames
                                .takeIf { it.isNotEmpty() }
                                ?.joinToString()
                                ?.let { "$it added" }
                                ?: "a change by you"
                        "${dateText(LocalDate.parse(change.happenedAt.take(ISO_DATE)), withYear = false)}   $what"
                    }
            }
        val here =
            when {
                changes.size > CHANGES_SHOWN -> changes.take(CHANGES_SHOWN) + "and more"
                changes.isEmpty() && ledger.mark() != binding.syncedMark -> listOf("Settings or strategies")
                else -> changes
            }
        return TwoCopies(
            since = agreed?.at?.let { day(it) },
            cloud = comparison.copies.map { CopyLine(it, "Uploaded from ${it.device}, ${moment(it.uploadedAt)}${size(it)}") },
            here = here,
            changedHere = ledger.mark() != binding.syncedMark,
            canKeepHere = comparison.standing != Standing.DOWNLOAD || comparison.copies.size > 1,
            needsPassword = !cloud.isUnlocked(ledger.location),
        )
    }

    /** Keeps the cloud's [copy]: this device's, if it has changes, is set aside. */
    suspend fun keepTheirs(
        copy: CloudCopy,
        several: Boolean,
        password: String? = null,
        onProgress: (Progress) -> Unit = {},
    ): CloudDone {
        val ledger = ledger ?: return CloudDone.Done
        return attempt {
            password?.let { cloud.unlock(ledger.location, it) }
            if (!beforeReplacing()) return@attempt CloudDone.Done
            val downloaded = cloud.download(databases, copy, discardChanges = true, onProgress)
            // With several in the cloud, uploading the taken one leaves only it.
            if (several) {
                val shown = (cloud.check(downloaded.ledger).copies).mapTo(mutableSetOf()) { it.mark }
                val _ = cloud.upload(downloaded.ledger, shown, onProgress)
            }
            CloudDone.Done
        }
    }

    /** Keeps this device's, writing over [shown], which are set aside. */
    suspend fun keepMine(
        shown: List<CopyLine>,
        password: String? = null,
        onProgress: (Progress) -> Unit = {},
    ): CloudDone {
        val ledger = ledger ?: return CloudDone.Done
        return attempt {
            password?.let { cloud.unlock(ledger.location, it) }
            val result = cloud.upload(ledger, shown.mapTo(mutableSetOf()) { it.copy.mark }, onProgress)
            if (result is UploadResult.Refused) CloudDone.Choose else CloudDone.Done
        }
    }

    /**
     * Gives the open database a copy in [account]'s cloud under [name], and uploads it. [replace] writes over what has
     * the name, which is then set aside.
     */
    suspend fun keep(
        account: CloudAccount,
        name: String,
        password: String,
        replace: Boolean = false,
        onProgress: (Progress) -> Unit = {},
    ): Connected {
        val ledger = ledger ?: return Connected.Done
        return cloud.keepCopy(ledger, account, name, password, replace, onProgress)
    }

    /** The name that a copy of the open database would have, which is its file's. */
    fun suggestedName(): String = databaseName(ledger?.location.orEmpty())

    /** Stops keeping a copy. It stays in the cloud. */
    fun stopKeeping() {
        ledger?.let { cloud.disconnect(it.location, it) }
    }

    /** The database's location, or null when none is open. */
    val location: String? get() = ledger?.location

    var removeOnClose: Boolean
        get() = ledger?.let { memory.removeOnClose(it.location) } ?: false
        set(value) {
            ledger?.let { memory.rememberRemoveOnClose(it.location, value) }
        }

    /**
     * What to ask before the database is closed, or null when there is nothing to ask: when the cloud has its changes. A
     * database that is to be removed once it is there is then removed without a question.
     */
    suspend fun closeQuestion(): CloseQuestion? {
        val question = cloud.closeQuestion(databases) ?: return null
        if (question.changed) return question
        if (removeOnClose) {
            val _ = close(CloseChoice(upload = false, keepLocal = false))
        }
        return null
    }

    /** Closes, and says what went wrong, if something did. The database is closed either way. */
    suspend fun close(
        choice: CloseChoice,
        onProgress: (Progress) -> Unit = {},
    ): String? = cloud.close(databases, choice, onProgress).problem?.let(::closeWords)

    /** Whether [password] opens the copy, so that a mistyped one is noticed before anything is closed. */
    suspend fun unlocks(password: String): CloudDone {
        val ledger = ledger ?: return CloudDone.Done
        return attempt {
            cloud.unlock(ledger.location, password)
            CloudDone.Done
        }
    }

    // Started on the scope that outlives the pages, so that leaving one doesn't cancel it.
    private suspend fun attempt(work: suspend () -> CloudDone): CloudDone = scope.async { tried(work) }.await()

    private suspend fun tried(work: suspend () -> CloudDone): CloudDone =
        runCatchingCancellable { work() }.getOrElse { failure ->
            when (failure) {
                is ArchiveDecryptionException -> CloudDone.WrongPassword
                is ChangesNotInCloud -> CloudDone.Choose
                else -> CloudDone.Failed(words(failure))
            }
        }

    private fun words(failure: Throwable): String = failure.message ?: "The cloud couldn't be reached"

    private fun closeWords(problem: CloseProblem): String =
        when (problem) {
            CloseProblem.PASSWORD_NEEDED, CloseProblem.WRONG_PASSWORD -> {
                "The password didn't open the copy. The database is kept here"
            }

            CloseProblem.CLOUD_UNAVAILABLE -> {
                "The cloud couldn't be reached. The database is kept here, and can be uploaded next time"
            }

            CloseProblem.CHANGED_IN_CLOUD -> {
                "Another device uploaded meanwhile. Nothing was written over. You choose when it is opened next"
            }

            CloseProblem.NOT_IN_CLOUD -> {
                "It was kept on this device, as the cloud doesn't have it as it is"
            }
        }

    private fun day(at: Instant): String = dateText(at.toLocalDateTime(TimeZoneContext.System.currentTimeZone()).date, withYear = false)

    private fun moment(at: Instant): String {
        val local = at.toLocalDateTime(TimeZoneContext.System.currentTimeZone())
        return "${dateText(local.date, withYear = false)} at ${timeText(local.time)}"
    }

    private fun size(copy: CloudCopy): String = copy.sizeBytes?.let { " · ${sizeText(it)}" }.orEmpty()

    private companion object {
        const val ISO_DATE = 10
    }
}

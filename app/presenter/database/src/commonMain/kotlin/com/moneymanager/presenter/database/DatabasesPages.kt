package com.moneymanager.presenter.database

import com.moneymanager.archive.ArchiveDecryptionException
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.presenter.parts.Preview
import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.presenter.status.databaseName
import com.moneymanager.presenter.wizard.Opened
import com.moneymanager.presenter.wizard.Places
import com.moneymanager.presenter.wizard.StartPages
import com.moneymanager.remotestorage.sync.CloudDatabase
import com.moneymanager.remotestorage.sync.CloudDatabases
import com.moneymanager.sampledata.SampleSize
import com.moneymanager.sampledata.generateSampleData
import com.moneymanager.session.Databases
import com.moneymanager.tasks.Progress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import kotlin.time.Instant

/** A database of this device's list. */
data class DatabaseRow(
    val location: String,
    val name: String,
    val inCloud: Boolean,
    val isOpen: Boolean,
    /** It isn't where it was, and has no copy to take it from. */
    val missing: Boolean,
    /** It was removed from this device once the cloud had it, and can be taken from there again. */
    val onlyInCloud: Boolean = false,
) {
    /** Said after its name. */
    val says: String
        get() =
            listOfNotNull(
                "not found".takeIf { missing },
                "open".takeIf { isOpen },
                "in the cloud".takeIf { inCloud && !onlyInCloud },
                "only in the cloud".takeIf { onlyInCloud },
            ).joinToString()
}

/** What has to be known of a database before it is deleted. */
data class Deletion(
    val row: DatabaseRow,
    /** What happens to what isn't anywhere else. */
    val says: String,
)

/**
 * The databases of this device (docs/v2/design/ui/setup-database.md, "Databases"): choosing one opens it, and others are
 * made, opened, taken off the list and deleted.
 */
class DatabasesPages(
    private val databases: Databases,
    private val cloud: CloudDatabases,
    private val start: StartPages,
    private val places: Places,
    /** Outlives the pages: opening another database replaces them, and must not be cut short by that. */
    private val scope: CoroutineScope,
    /** Why the open database can't be left now, or null when it can. It waits for what is being saved. */
    private val beforeLeaving: suspend () -> String? = { null },
    private val now: () -> Instant = { Clock.System.now() },
    private val openingSplash: () -> AutoCloseable? = { null },
) {
    val hasCloud: Boolean get() = start.hasCloud

    suspend fun list(): List<DatabaseRow> =
        withContext(ioDispatcher) {
            databases.listed().map { database ->
                val binding = cloud.binding(database.location)
                DatabaseRow(
                    database.location,
                    binding?.name ?: databaseName(database.location),
                    binding != null,
                    database.isOpen,
                    !database.isThere && binding == null,
                    !database.isThere && binding != null,
                )
            }
        }

    /** Whether the open database has changes that its copy in the cloud hasn't. */
    suspend fun leavesChanges(): Boolean {
        val ledger = databases.current.value ?: return false
        val binding = cloud.binding(ledger.location) ?: return false
        return ledger.mark() != binding.syncedMark
    }

    /** Where a new database is offered. */
    suspend fun suggested(): String = places.newLocation()

    suspend fun switchTo(location: String): Opened = leaving { start.openFile(location) }

    /** Takes one that is only in the cloud from there again, the copy uploaded last if there are several, and opens it. */
    suspend fun restore(
        location: String,
        password: String,
        onProgress: (Progress) -> Unit = {},
    ): Opened =
        leaving {
            val failure =
                runCatchingCancellable {
                    cloud.unlock(location, password)
                    cloud.restore(location, onProgress) { copies -> copies.maxBy { it.uploadedAt } }
                    val _ = databases.open(location)
                }.exceptionOrNull()
            when (failure) {
                null -> Opened.Done
                is ArchiveDecryptionException -> Opened.WrongPassword
                else -> Opened.Failed(failure.message ?: "It couldn't be taken")
            }
        }

    suspend fun create(location: String): Opened = leaving { start.startAt(location) }

    /** A new database with made-up money, to try things. It is never added to one in use. */
    suspend fun createSample(onProgress: (Progress) -> Unit = {}): Opened =
        leaving {
            val location = places.locationFor("Sample")
            val failure =
                runCatchingCancellable {
                    val _ =
                        databases.create(location) { ledger ->
                            generateSampleData(ledger.database, SampleSize.SMALL, seed = 1, now = now(), progress = onProgress)
                        }
                }.exceptionOrNull()
            if (failure == null) Opened.Done else Opened.Failed(failure.message ?: "It couldn't be made")
        }

    suspend fun browse(): Result<List<CloudDatabase>> = start.browse()

    suspend fun openFromCloud(
        database: CloudDatabase,
        password: String,
        copy: Int,
        onProgress: (Progress) -> Unit = {},
    ): Opened = leaving { start.openFromCloud(database, password, copy, onProgress) }

    private suspend fun leaving(open: suspend () -> Opened): Opened =
        scope
            .async {
                beforeLeaving()?.let { return@async Opened.Failed(it) }
                openingSplash().use { open() }
            }.await()

    /** Takes one off the list, and leaves its file. */
    suspend fun forget(row: DatabaseRow): SaveOutcome<Preview> = attempt { databases.forget(row.location) }

    /** What to say before [row] is deleted. */
    suspend fun deletion(row: DatabaseRow): Deletion =
        withContext(ioDispatcher) {
            val says =
                when (cloud.copyHasEverything(row.location)) {
                    null -> "It has no copy in the cloud, so what is in it can't be got back."
                    true -> "The copy in the cloud stays, and has everything that this one has."
                    false -> "The copy in the cloud stays, but lacks changes that only this one has. They can't be got back."
                }
            Deletion(row, says)
        }

    /** Deletes the file, after [typed] is seen to be the name of the database. Its copy in the cloud stays. */
    suspend fun delete(
        row: DatabaseRow,
        typed: String,
    ): SaveOutcome<Preview> =
        attempt {
            require(typed.trim() == row.name) { "That isn't its name" }
            databases.delete(row.location)
            cloud.disconnect(row.location)
        }

    /** Finds one that was moved, at [location]. */
    suspend fun find(
        row: DatabaseRow,
        location: String,
    ): SaveOutcome<Preview> =
        attempt {
            databases.relocate(row.location, location)
            cloud.moved(row.location, location)
        }

    private suspend fun attempt(work: suspend () -> Unit): SaveOutcome<Preview> =
        withContext(ioDispatcher) {
            val failure = runCatchingCancellable { work() }.exceptionOrNull()
            if (failure == null) SaveOutcome.Saved() else SaveOutcome.Refused(failure.message.orEmpty())
        }
}

package com.moneymanager.presenter.wizard

import com.moneymanager.archive.ArchiveDecryptionException
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.remotestorage.sync.CloudAccount
import com.moneymanager.remotestorage.sync.CloudDatabase
import com.moneymanager.remotestorage.sync.CloudDatabases
import com.moneymanager.session.Databases
import com.moneymanager.session.Startup
import com.moneymanager.tasks.Progress

/** What a try at opening a database came to. */
sealed interface Opened {
    data object Done : Opened

    /** The password didn't open the copy, and nothing changed. */
    data object WrongPassword : Opened

    data class Failed(
        val says: String,
    ) : Opened
}

/** Where a device keeps its databases, which only the front end knows. */
interface Places {
    /** Where a first database goes, or the next one that is free. */
    suspend fun newLocation(): String

    /** Where one taken from the cloud under [name] goes. */
    suspend fun locationFor(name: String): String

    /** A database that version 1 of the app left on this device, or null. */
    val version1: String? get() = null
}

/**
 * Choosing a database (docs/v2/design/ui/wizard.md): before there is one, and so before anything else. [account] is the
 * cloud that databases can be opened from, or null where there is none.
 */
class StartPages(
    private val databases: Databases,
    private val cloud: CloudDatabases,
    private val places: Places,
    private val account: CloudAccount?,
    /** The database opened last, when it is no longer there. */
    val gone: String? = null,
) {
    val hasCloud: Boolean get() = account != null

    /** The database that someone who had version 1 still has, to be told what becomes of it. */
    val version1: String? get() = places.version1

    /** [gone] was removed from this device once the cloud had it, and can be taken from there again. */
    val isRemoved: Boolean get() = gone != null && cloud.binding(gone) != null

    /** Downloads [gone] again, the copy uploaded last if there are several, and opens it. */
    suspend fun restore(
        password: String,
        onProgress: (Progress) -> Unit = {},
    ): Opened =
        opening {
            val location = checkNotNull(gone)
            cloud.unlock(location, password)
            cloud.restore(location, onProgress) { copies -> copies.maxBy { it.uploadedAt } }
            val _ = databases.open(location)
        }

    /** Creates the first database at the obvious place. It asks nothing. */
    suspend fun start(): Opened = opening { databases.create(places.newLocation()) }

    /** Creates one at [location], which a person chose. */
    suspend fun startAt(location: String): Opened = opening { databases.create(location) }

    suspend fun openFile(location: String): Opened =
        opening {
            val _ =
                when (val startup = databases.startup(location)) {
                    is Startup.Open -> databases.open(startup.location)
                    else -> error("There is no database at $location")
                }
        }

    /** The databases in the cloud, signing in if need be. */
    suspend fun browse(): Result<List<CloudDatabase>> = runCatchingCancellable { cloud.browse(checkNotNull(account)) }

    /** Downloads the copy of [database] that was uploaded last, or [copyIndex] of several, and opens it. */
    suspend fun openFromCloud(
        database: CloudDatabase,
        password: String,
        copyIndex: Int = 0,
        onProgress: (Progress) -> Unit = {},
    ): Opened =
        opening {
            val location =
                cloud.openFromCloud(
                    checkNotNull(account),
                    database.copies[copyIndex],
                    places.locationFor(database.name),
                    password,
                    onProgress,
                )
            val _ = databases.open(location)
        }

    private suspend fun opening(work: suspend () -> Unit): Opened {
        val failure = runCatchingCancellable { work() }.exceptionOrNull() ?: return Opened.Done
        return if (failure is ArchiveDecryptionException) {
            Opened.WrongPassword
        } else {
            Opened.Failed(failure.message ?: "It couldn't be opened")
        }
    }
}

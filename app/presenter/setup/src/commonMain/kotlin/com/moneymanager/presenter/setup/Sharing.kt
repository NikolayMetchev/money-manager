package com.moneymanager.presenter.setup

import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.database.sql.MoneyManagerDatabase
import com.moneymanager.presenter.core.Memory
import com.moneymanager.presenter.core.Remembered
import com.moneymanager.remotestorage.RemoteStorageProvider
import com.moneymanager.remotestorage.RemoteStorageProviderFactory
import com.moneymanager.remotestorage.sync.CloudAccount
import com.moneymanager.remotestorage.unattended
import com.moneymanager.strategycatalog.DifferingPart
import com.moneymanager.strategycatalog.KeepSide
import com.moneymanager.strategycatalog.LibraryItem
import com.moneymanager.strategycatalog.LibraryState
import com.moneymanager.strategycatalog.StrategyLibrary
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer

/** The folder of the cloud that holds the shared strategies, one file each. */
const val STRATEGY_FOLDER = "Strategies 2"

private val SHARED = Remembered<CloudAccount?>("sharing", CloudAccount.serializer().nullable, null)

/** How many differed the last time the folder was read, which the Set-up list says without reading it. */
private val DIFFERING = Remembered("sharingDiffers", Int.serializer(), 0)

/** A strategy that both sides changed, or that can't be read. */
data class SharedItem(
    val name: String,
    val says: String,
    val parts: List<DifferingPart>,
    /** Which side to keep can be chosen. */
    val conflict: Boolean,
)

data class SharingPage(
    val on: Boolean,
    /** What it is shared through, such as Google Drive. */
    val through: String,
    val differing: List<SharedItem> = emptyList(),
    /** Why the folder couldn't be read, with signing in again as what may help. */
    val problem: String? = null,
)

/** What a sync did, or why it couldn't. */
data class Synced(
    val says: String,
    val failed: Boolean = false,
)

/**
 * Sharing strategies between a person's databases (docs/v2/design/ui/setup-imports.md, "Sharing between devices"). Null
 * [account] means that this build has no cloud.
 */
class SharingPages(
    private val database: MoneyManagerDatabase,
    private val memory: Memory,
    private val account: CloudAccount?,
    private val providers: RemoteStorageProviderFactory,
) {
    /** Whether there is a cloud to share through. */
    val available: Boolean get() = account != null || memory[SHARED] != null

    private fun folder(shared: CloudAccount): RemoteStorageProvider = providers.create(shared.providerId, shared.config, STRATEGY_FOLDER)

    private fun through(providerId: String): String = providers.types().firstOrNull { it.id == providerId }?.displayName ?: providerId

    /** How sharing stands. It asks the person nothing: what would needs "Sign in again". */
    suspend fun page(): SharingPage =
        withContext(ioDispatcher) {
            val shared = memory[SHARED] ?: return@withContext SharingPage(false, account?.let { through(it.providerId) }.orEmpty())
            val page = SharingPage(true, through(shared.providerId))
            runCatchingCancellable {
                unattended { differing(StrategyLibrary(database, folder(shared)).status()) }
            }.fold(
                { page.copy(differing = it) },
                { page.copy(problem = it.message ?: "The shared strategies couldn't be read") },
            )
        }

    /** How many differed when last read, without asking the cloud. */
    fun differed(): Int = if (memory[SHARED] == null) 0 else memory[DIFFERING]

    /** Turns sharing on, signing in if that is needed, and syncs. */
    suspend fun turnOn(): Synced {
        val shared = account ?: return Synced("There is no cloud here", failed = true)
        return withContext(ioDispatcher) {
            runCatchingCancellable {
                val folder = folder(shared)
                if (!folder.isSignedIn()) folder.signIn()
                memory[SHARED] = shared
                run(shared, emptyMap())
            }.getOrElse { Synced(it.message ?: "It couldn't be turned on", failed = true) }
        }
    }

    /** Both sides are kept as they are. */
    fun turnOff() {
        memory[SHARED] = null
    }

    suspend fun signIn(): Synced =
        withContext(ioDispatcher) {
            val shared = memory[SHARED] ?: return@withContext Synced("Sharing is off", failed = true)
            runCatchingCancellable {
                folder(shared).signIn()
                run(shared, emptyMap())
            }.getOrElse { Synced(it.message ?: "Signing in didn't work", failed = true) }
        }

    /** Brings both sides up to date, and each conflict that [keep] names. */
    suspend fun sync(keep: Map<String, KeepSide> = emptyMap()): Synced =
        withContext(ioDispatcher) {
            val shared = memory[SHARED] ?: return@withContext Synced("Sharing is off", failed = true)
            runCatchingCancellable { run(shared, keep) }.getOrElse { Synced(it.message ?: "It couldn't be synced", failed = true) }
        }

    private suspend fun run(
        shared: CloudAccount,
        keep: Map<String, KeepSide>,
    ): Synced {
        val library = StrategyLibrary(database, folder(shared))
        val before = library.status()
        val after = library.sync(keep)
        val _ = differing(after)
        val done =
            before
                .groupingBy { done(it) }
                .eachCount()
                .filterKeys { it != null }
                .map { [what, count] -> "$count $what" }
        return Synced(done.joinToString().ifEmpty { "Nothing to do" })
    }

    private fun done(item: LibraryItem): String? =
        when (item.state) {
            LibraryState.ADDED_THERE -> "added here"
            LibraryState.CHANGED_THERE -> "updated here"
            LibraryState.ADDED_HERE -> "added to the folder"
            LibraryState.CHANGED_HERE -> "updated in the folder"
            LibraryState.REMOVED_THERE -> "removed here"
            LibraryState.REMOVED_HERE -> "removed from the folder"
            LibraryState.SAME, LibraryState.CONFLICT, LibraryState.UNREADABLE -> null
        }

    private fun differing(items: List<LibraryItem>): List<SharedItem> {
        val found =
            items.mapNotNull { item ->
                when (item.state) {
                    LibraryState.CONFLICT -> {
                        SharedItem(item.name, "Changed here and in the folder", item.parts, conflict = true)
                    }

                    LibraryState.UNREADABLE -> {
                        SharedItem(item.name, item.problems.firstOrNull() ?: "Can't be read", emptyList(), conflict = false)
                    }

                    else -> {
                        null
                    }
                }
            }
        memory[DIFFERING] = found.size
        return found
    }
}

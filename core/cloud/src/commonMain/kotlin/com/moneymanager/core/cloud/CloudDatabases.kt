package com.moneymanager.core.cloud

import com.moneymanager.archive.ArchiveCodec
import com.moneymanager.core.db.Ledger
import com.moneymanager.core.db.LedgerStore
import com.moneymanager.core.session.DatabaseHooks
import com.moneymanager.core.session.Databases
import com.moneymanager.localsettings.KEY_ARCHIVE_COMPRESSION_LEVEL
import com.moneymanager.localsettings.LocalSettings
import com.moneymanager.remotestorage.RemoteStorageProviderFactory
import com.moneymanager.tasks.Progress
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

private const val NEWER_COPY = "A newer copy of this database is in the cloud. Download it before changing anything."
private const val REPLACING = "The database is being replaced by the copy in the cloud."

private const val SNAPSHOT_AT = 0.1f
private const val ENCRYPT_AT = 0.4f
private const val UPLOAD_AT = 0.7f
private const val DOWNLOAD_AT = 0.1f
private const val DECRYPT_AT = 0.5f
private const val WRITE_AT = 0.8f

/** What the last comparison of the database at [location] found. */
data class CloudStatus(
    val location: String,
    val comparison: Comparison,
)

/** A database found in the cloud, to be opened on this device. */
data class CloudDatabase(
    val name: String,
    /** More than one when two devices uploaded without seeing each other. */
    val copies: List<CloudCopy>,
)

sealed interface UploadResult {
    /** [after] is how things stand now: not [Standing.SAME] when another device uploaded at the same time. */
    data class Uploaded(
        val after: Comparison,
    ) : UploadResult

    data object AlreadyThere : UploadResult

    /** Nothing was uploaded, as the cloud holds what this device hasn't seen. */
    data class Refused(
        val comparison: Comparison,
    ) : UploadResult
}

/**
 * Databases that are also kept in the cloud, compressed and encrypted. The database here is what is used; the copy is
 * uploaded and downloaded as a whole. Pass this to [Databases] as its hooks, so that a database that is bound to a copy is
 * fetched when it isn't here, and locked when the copy is newer.
 *
 * A password is kept in memory only, for as long as this object lives.
 */
class CloudDatabases(
    private val store: LedgerStore,
    private val settings: LocalSettings,
    private val providers: RemoteStorageProviderFactory,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : DatabaseHooks {
    private val bindings = CloudBindings(settings)
    private val passwords = mutableMapOf<String, String>()
    private val found = MutableStateFlow<CloudStatus?>(null)

    val status: StateFlow<CloudStatus?> = found.asStateFlow()

    /** zlib's level, 1 (fastest) to 9 (smallest), that uploads are compressed at. */
    var compressionLevel: Int
        get() =
            settings
                .getString(KEY_ARCHIVE_COMPRESSION_LEVEL)
                ?.toIntOrNull()
                ?.coerceIn(ArchiveCodec.MIN_COMPRESSION_LEVEL, ArchiveCodec.MAX_COMPRESSION_LEVEL)
                ?: ArchiveCodec.DEFAULT_COMPRESSION_LEVEL
        set(value) =
            settings.putString(
                KEY_ARCHIVE_COMPRESSION_LEVEL,
                value.coerceIn(ArchiveCodec.MIN_COMPRESSION_LEVEL, ArchiveCodec.MAX_COMPRESSION_LEVEL).toString(),
            )

    fun binding(location: String): CloudBinding? = bindings.of(store.canonical(location))

    fun isUnlocked(location: String): Boolean = store.canonical(location) in passwords

    override suspend fun canBring(location: String): Boolean = binding(location) != null

    override suspend fun beforeOpening(
        location: String,
        onProgress: (Progress) -> Unit,
    ) {
        val binding = bindings.of(location) ?: return
        if (store.exists(location)) return
        bring(binding, ::only, onProgress)
    }

    /**
     * Downloads the database that is bound to [location] and isn't there, taking what [choose] picks from the current copies.
     * Opening it does this too, but fails when there are several.
     */
    suspend fun restore(
        location: String,
        onProgress: (Progress) -> Unit = {},
        choose: (List<CloudCopy>) -> CloudCopy,
    ) {
        val binding = requireNotNull(binding(location)) { "The database has no copy in the cloud" }
        require(!store.exists(binding.location)) { "There is already a database at ${binding.location}." }
        bring(binding, choose, onProgress)
    }

    private suspend fun bring(
        binding: CloudBinding,
        choose: (List<CloudCopy>) -> CloudCopy,
        onProgress: (Progress) -> Unit,
    ) {
        val password = passwords[binding.location] ?: throw CloudPasswordNeeded(binding.location)
        val copies = copies(binding.account)
        val copy = choose(copies.files(binding.name).current())
        fetch(copies, copy, binding.location, password, onProgress)
        bindings.save(binding.copy(syncedMark = copy.mark, behind = false))
    }

    override suspend fun afterOpening(ledger: Ledger) {
        found.value = null
        if (bindings.of(ledger.location)?.behind == true) ledger.lockWrites(NEWER_COPY)
    }

    /** The databases in [account]'s cloud, signing in if needed. */
    suspend fun browse(account: CloudAccount): List<CloudDatabase> =
        copies(account)
            .all()
            .groupBy { it.database }
            .map { [name, files] -> CloudDatabase(name, files.current()) }
            .sortedBy { it.name }

    /**
     * Gives the open database a copy in the cloud under [name], and uploads it. A name that is taken is refused with
     * [CloudNameTaken] unless [replace] says to write over what is there.
     */
    suspend fun connect(
        ledger: Ledger,
        account: CloudAccount,
        name: String,
        password: String,
        replace: Boolean = false,
        onProgress: (Progress) -> Unit = {},
    ) {
        requireDatabaseName(name)
        require(password.isNotEmpty()) { "A password is needed" }
        val copies = copies(account)
        val there = copies.files(name)
        if (there.isNotEmpty() && !replace) throw CloudNameTaken(there.current())
        val binding = CloudBinding(ledger.location, account, name)
        val result = push(ledger, binding, password, copies, there.mapTo(mutableSetOf()) { it.mark }, onProgress)
        // Another device uploaded under this name while this one was packing.
        if (result is UploadResult.Refused) {
            disconnect(ledger.location, ledger)
            throw CloudNameTaken(result.comparison.copies)
        }
        passwords[ledger.location] = password
    }

    /**
     * Downloads [copy] to [location], where there must be no database, and binds it there. Open it with [Databases.open]
     * afterwards. A wrong password fails with `ArchiveDecryptionException` and leaves nothing behind.
     */
    suspend fun openFromCloud(
        account: CloudAccount,
        copy: CloudCopy,
        location: String,
        password: String,
        onProgress: (Progress) -> Unit = {},
    ): String {
        val target = store.canonical(location)
        require(!store.exists(target)) { "There is already a database at $target." }
        fetch(copies(account), copy, target, password, onProgress)
        bindings.save(CloudBinding(target, account, copy.database, syncedMark = copy.mark))
        passwords[target] = password
        return target
    }

    /**
     * Takes the password for the database at [location], once it is seen to open the copy in the cloud: a mistyped one
     * would otherwise encrypt the next upload. Fails with `ArchiveDecryptionException`.
     */
    suspend fun unlock(
        location: String,
        password: String,
    ) {
        val binding = requireNotNull(binding(location)) { "The database has no copy in the cloud" }
        val copies = copies(binding.account)
        copies.files(binding.name).current().firstOrNull()?.let {
            val bytes = copies.download(it)
            withContext(dispatcher) { ArchiveCodec.unpack(bytes, password) }
        }
        passwords[binding.location] = password
    }

    /** Signs in afresh, for a sign-in that the provider no longer accepts. */
    suspend fun signInAgain(location: String) {
        val account = requireNotNull(binding(location)) { "The database has no copy in the cloud" }.account
        providers.create(account.providerId, account.config, CLOUD_FOLDER).signIn()
    }

    /** Forgets the copy of the database at [location], which stays in the cloud. [open] is the database, if it is open. */
    fun disconnect(
        location: String,
        open: Ledger? = null,
    ) {
        val at = store.canonical(location)
        bindings.remove(at)
        passwords -= at
        open?.unlockWrites()
        if (found.value?.location == at) found.value = null
    }

    /** Compares the open database with its copy, and locks or unlocks it accordingly. Needs no password. */
    suspend fun check(ledger: Ledger): Comparison {
        val binding = bound(ledger)
        return note(ledger, binding, copies(binding.account).files(binding.name).current())
    }

    /**
     * Uploads the open database. It is refused when the cloud holds a copy that this device never saw, unless its mark is
     * among [replacing]: what a person was shown and chose to write over.
     */
    suspend fun upload(
        ledger: Ledger,
        replacing: Set<String> = emptySet(),
        onProgress: (Progress) -> Unit = {},
    ): UploadResult {
        val binding = bound(ledger)
        val password = passwords[ledger.location] ?: throw CloudPasswordNeeded(ledger.location)
        val copies = copies(binding.account)
        val current = copies.files(binding.name).current()
        if (current.singleOrNull()?.mark == ledger.mark()) {
            note(ledger, binding, current)
            return UploadResult.AlreadyThere
        }
        return push(ledger, binding, password, copies, replacing, onProgress)
    }

    /**
     * Replaces the open database with [copy], or with the only one there is, and opens it again. Changes that aren't in the
     * cloud are only thrown away when [discardChanges] says so. A failure at any point leaves the database as it was.
     */
    suspend fun download(
        databases: Databases,
        copy: CloudCopy? = null,
        discardChanges: Boolean = false,
        onProgress: (Progress) -> Unit = {},
    ): Ledger {
        val ledger = checkNotNull(databases.current.value) { "No database is open" }
        val binding = bound(ledger)
        val password = passwords[ledger.location] ?: throw CloudPasswordNeeded(ledger.location)
        val before = ledger.writeLock
        // Nothing may be written between looking for changes and putting the other file in place.
        ledger.lockWrites(REPLACING)
        var replaced = false
        try {
            val copies = copies(binding.account)
            val current = copies.files(binding.name).current()
            val wanted = copy ?: only(current)
            val here = ledger.mark()
            if (wanted.mark == here) {
                note(ledger, binding, current)
                replaced = true
                return ledger
            }
            if (here != binding.syncedMark && !discardChanges) throw ChangesNotInCloud()
            onProgress(Progress("Downloading from the cloud", DOWNLOAD_AT))
            val image = unpack(copies, wanted, password, onProgress)
            val opened =
                databases.replaceOpen {
                    // Another program may have saved to it during the download, which this one's lock doesn't stop.
                    if (!discardChanges) requireUnchanged(ledger.location, here)
                    onProgress(Progress("Writing the database", WRITE_AT))
                    store.replace(ledger.location, image)
                    bindings.save(binding.copy(syncedMark = wanted.mark, behind = false))
                }
            replaced = true
            found.value = CloudStatus(opened.location, Comparison(Standing.SAME, listOf(wanted)))
            onProgress(Progress("Downloaded", 1f))
            return opened
        } finally {
            if (!replaced) {
                if (before == null) ledger.unlockWrites() else ledger.lockWrites(before)
            }
        }
    }

    internal suspend fun marksInCloud(binding: CloudBinding): List<String> =
        copies(binding.account).files(binding.name).current().map { it.mark }

    /** Whether the database at [location], which isn't open here, was saved to since it had [mark]. */
    internal suspend fun hasChangedSince(
        location: String,
        mark: String,
    ): Boolean = store.exists(location) && store.open(location).use { it.mark() } != mark

    private suspend fun requireUnchanged(
        location: String,
        mark: String,
    ) {
        if (hasChangedSince(location, mark)) throw ChangesNotInCloud()
    }

    internal suspend fun deleteLocal(location: String) = store.delete(location)

    private fun bound(ledger: Ledger): CloudBinding =
        requireNotNull(bindings.of(ledger.location)) { "The database has no copy in the cloud" }

    private suspend fun copies(account: CloudAccount): CloudCopies {
        val provider = providers.create(account.providerId, account.config, CLOUD_FOLDER)
        if (!provider.isSignedIn()) provider.signIn()
        return CloudCopies(provider)
    }

    private fun only(current: List<CloudCopy>): CloudCopy =
        when (current.size) {
            0 -> throw NoCloudCopy()
            1 -> current.single()
            else -> throw SeveralCloudCopies(current)
        }

    private suspend fun unpack(
        copies: CloudCopies,
        copy: CloudCopy,
        password: String,
        onProgress: (Progress) -> Unit,
    ): ByteArray {
        val bytes = copies.download(copy)
        onProgress(Progress("Decrypting", DECRYPT_AT))
        return withContext(dispatcher) { ArchiveCodec.unpack(bytes, password) }
    }

    private suspend fun fetch(
        copies: CloudCopies,
        copy: CloudCopy,
        location: String,
        password: String,
        onProgress: (Progress) -> Unit,
    ) {
        onProgress(Progress("Downloading from the cloud", DOWNLOAD_AT))
        val image = unpack(copies, copy, password, onProgress)
        onProgress(Progress("Writing the database", WRITE_AT))
        store.replace(location, image)
        onProgress(Progress("Downloaded", 1f))
    }

    private suspend fun push(
        ledger: Ledger,
        binding: CloudBinding,
        password: String,
        copies: CloudCopies,
        replacing: Set<String>,
        onProgress: (Progress) -> Unit,
    ): UploadResult {
        onProgress(Progress("Compacting the database", SNAPSHOT_AT))
        var mark: String
        var image: ByteArray
        // The mark has to be the one that is inside the image, so a write in between means taking it again.
        do {
            mark = ledger.mark()
            image = ledger.image()
        } while (ledger.mark() != mark)
        onProgress(Progress("Encrypting", ENCRYPT_AT))
        val packed = withContext(dispatcher) { ArchiveCodec.pack(image, password, compressionLevel) }
        // Looked at only now, as all of the above takes long enough for another device to upload.
        val files = copies.files(binding.name)
        val current = files.current()
        val unseen = current.filter { it.mark != mark && it.mark != binding.syncedMark && it.mark !in replacing }
        if (unseen.isNotEmpty()) return UploadResult.Refused(note(ledger, binding, current))
        onProgress(Progress("Uploading to the cloud", UPLOAD_AT))
        copies.upload(binding.name, mark, packed, files)
        val synced = binding.copy(syncedMark = mark, behind = false)
        bindings.save(synced)
        val after = note(ledger, synced, copies.files(binding.name).current())
        onProgress(Progress("Uploaded", 1f))
        return UploadResult.Uploaded(after)
    }

    private suspend fun note(
        ledger: Ledger,
        binding: CloudBinding,
        current: List<CloudCopy>,
    ): Comparison {
        val here = ledger.mark()
        val standing = standing(here, binding.syncedMark, current.map { it.mark })
        val synced = if (standing == Standing.SAME) here else binding.syncedMark
        bindings.save(binding.copy(syncedMark = synced, behind = standing.locksWrites))
        if (standing.locksWrites) ledger.lockWrites(NEWER_COPY) else ledger.unlockWrites()
        val comparison = Comparison(standing, current)
        found.value = CloudStatus(ledger.location, comparison)
        return comparison
    }
}

package com.moneymanager.remotestorage.sync

import app.cash.sqldelight.async.coroutines.awaitAsOne
import co.touchlab.kermit.Logger
import com.moneymanager.archive.ArchiveCodec
import com.moneymanager.archive.ArchiveDecryptionException
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.database.Ledger
import com.moneymanager.database.LedgerStore
import com.moneymanager.localsettings.KEY_ARCHIVE_COMPRESSION_LEVEL
import com.moneymanager.localsettings.LocalSettings
import com.moneymanager.remotestorage.NeedsPerson
import com.moneymanager.remotestorage.RemoteAuthException
import com.moneymanager.remotestorage.RemoteStorageProviderFactory
import com.moneymanager.remotestorage.isUnattended
import com.moneymanager.remotestorage.unattended
import com.moneymanager.session.DatabaseHooks
import com.moneymanager.session.Databases
import com.moneymanager.tasks.Progress
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlin.time.Clock

private val logger = Logger.withTag("CloudDatabases")

private const val NEWER_COPY = "A newer copy of this database is in the cloud. Download it before changing anything."
private const val REPLACING = "The database is being replaced by the copy in the cloud."

private const val SNAPSHOT_AT = 0.1f
private const val ENCRYPT_AT = 0.4f
private const val UPLOAD_AT = 0.7f
private const val DOWNLOAD_AT = 0.1f
private const val DECRYPT_AT = 0.5f
private const val WRITE_AT = 0.8f

/** A database found in the cloud, to be opened on this device. */
data class CloudDatabase(
    val name: String,
    /** More than one when two devices uploaded without seeing each other. */
    val copies: List<CloudCopy>,
)

sealed interface UploadResult {
    /**
     * [after] is how things stand now: not [Standing.SAME] when another device uploaded at the same time. [setAside] is
     * where the copies that were written over are now kept on this device.
     */
    data class Uploaded(
        val after: Comparison,
        val setAside: List<String> = emptyList(),
    ) : UploadResult

    data object AlreadyThere : UploadResult

    /** Nothing was uploaded, as the cloud holds what this device hasn't seen. */
    data class Refused(
        val comparison: Comparison,
    ) : UploadResult
}

/** The database as it is after [CloudDatabases.download]. */
data class Downloaded(
    val ledger: Ledger,
    /** Where the database that was here is kept now, when it had changes that are lost by taking the copy. */
    val setAside: String? = null,
)

// What was seen of one database's copy since it was opened.
private data class Look(
    val copies: List<CloudCopy>? = null,
    val trouble: CloudTrouble? = null,
    val downloading: Boolean = false,
)

/**
 * Databases that are also kept in the cloud, compressed and encrypted. The database here is what is used; the copy is
 * uploaded and downloaded as a whole. Pass this to [Databases] as its hooks, so that a database that is bound to a copy is
 * fetched when it isn't here, and locked when the copy is newer.
 *
 * A password is kept in memory only, for as long as this object lives. [deviceName] is what this device is called, which
 * each upload says.
 */
class CloudDatabases(
    private val store: LedgerStore,
    private val settings: LocalSettings,
    private val providers: RemoteStorageProviderFactory,
    private val deviceName: () -> String,
    private val clock: Clock = Clock.System,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : DatabaseHooks {
    private val bindingChanges = MutableStateFlow(0L)
    private val looks = MutableStateFlow(emptyMap<String, Look>())
    private val bindings = CloudBindings(settings) { bindingChanges.update { it + 1 } }
    private val passwords = mutableMapOf<String, String>()
    private val setAside = SetAside(store, settings, clock)

    /**
     * How the open database and its copy stand, again whenever that changes: after a save, a look, an upload and while
     * downloading. Null when none is open or it has no copy. It asks the cloud nothing.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun status(databases: Databases): Flow<CloudState?> =
        databases.current
            .flatMapLatest { ledger ->
                if (ledger == null) {
                    flowOf(null)
                } else {
                    combine(ledger.marks(), looks, bindingChanges) { mark, seen, _ -> state(ledger.location, mark, seen) }
                }
            }.distinctUntilChanged()

    /**
     * Looks at the cloud without asking anyone anything: no browser is opened and no password asked. When that isn't
     * enough, or the cloud can't be reached, nothing fails: the state says why in [CloudState.trouble].
     */
    suspend fun look(ledger: Ledger): CloudState {
        val binding = bound(ledger)
        runCatchingCancellable {
            unattended { note(ledger, binding, copies(binding.account).files(binding.name).current()) }
        }.onFailure { failure ->
            logger.i(failure) { "Couldn't look at the cloud" }
            see(ledger.location) { it.copy(trouble = troubleOf(failure)) }
        }
        return checkNotNull(state(ledger.location, ledger.mark(), looks.value))
    }

    private fun state(
        location: String,
        mark: String,
        seen: Map<String, Look>,
    ): CloudState? {
        val binding = bindings.of(location) ?: return null
        val look = seen[location] ?: Look()
        val comparison =
            look.copies?.let { copies -> Comparison(standing(mark, binding.syncedMark, copies.map { it.mark }), copies) }
        val lock =
            when {
                look.downloading -> CloudLock.DOWNLOADING
                comparison == null -> CloudLock.SEEN_BEFORE.takeIf { binding.behind }
                comparison.standing == Standing.DOWNLOAD -> CloudLock.NEWER_COPY
                comparison.standing != Standing.BOTH_CHANGED -> null
                comparison.copies.size > 1 -> CloudLock.UPLOADED_TWICE
                else -> CloudLock.BOTH_CHANGED
            }
        val changed = mark != binding.syncedMark
        return CloudState(location, binding.name, changed, binding.agreed, comparison, lock, look.trouble)
    }

    private fun see(
        location: String,
        change: (Look) -> Look,
    ) = looks.update { it + (location to change(it[location] ?: Look())) }

    private fun troubleOf(failure: Throwable): CloudTrouble =
        when (failure) {
            is NeedsPerson if failure.what == NeedsPerson.What.CREDENTIALS_PASSWORD -> CloudTrouble.CREDENTIALS_LOCKED
            is NeedsPerson, is RemoteAuthException -> CloudTrouble.SIGN_IN_AGAIN
            else -> CloudTrouble.UNREACHABLE
        }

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

    /** The database was moved from [from] to [to], and keeps its copy. */
    fun moved(
        from: String,
        to: String,
    ) {
        val binding = binding(from) ?: return
        bindings.remove(binding.location)
        bindings.save(binding.copy(location = store.canonical(to)))
    }

    /**
     * Whether the copy in the cloud, as this device last saw it, has everything that the database at [location] has.
     * Null when it has no copy, or isn't here.
     */
    suspend fun copyHasEverything(location: String): Boolean? {
        val binding = binding(location) ?: return null
        if (!store.exists(binding.location)) return null
        return !binding.behind && store.open(binding.location).use { it.mark() } == binding.syncedMark
    }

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
        bindings.save(binding.copy(agreed = agreedAt(binding.location), behind = false))
    }

    override suspend fun afterOpening(ledger: Ledger) {
        looks.update { it - ledger.location }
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
     * [CloudNameTaken] unless [replace] says to write over what is there. What is written over is set aside on this device
     * first, when [password] opens it.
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
        val replacing = there.mapTo(mutableSetOf()) { it.mark }
        val result = push(ledger, binding, password, copies, replacing, sameDatabase = false, onProgress)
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
        bindings.save(CloudBinding(target, account, copy.database, agreedAt(target)))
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
        looks.update { it - at }
    }

    /**
     * Compares the open database with its copy, and locks or unlocks it accordingly. Needs no password of the copy, but
     * signs in if need be: [look] is the one that asks nothing.
     */
    suspend fun check(ledger: Ledger): Comparison {
        val binding = bound(ledger)
        return note(ledger, binding, copies(binding.account).files(binding.name).current())
    }

    /**
     * Uploads the open database. It is refused when the cloud holds a copy that this device never saw, unless its mark is
     * among [replacing]: what a person was shown and chose to write over. Each copy that is lost by it is set aside on
     * this device first.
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
        return push(ledger, binding, password, copies, replacing, sameDatabase = true, onProgress)
    }

    /**
     * Replaces the open database with [copy], or with the only one there is, and opens it again. Changes that aren't in the
     * cloud are only given up when [discardChanges] says so, and the database that has them is then set aside first. A
     * failure at any point leaves the database as it was.
     */
    suspend fun download(
        databases: Databases,
        copy: CloudCopy? = null,
        discardChanges: Boolean = false,
        onProgress: (Progress) -> Unit = {},
    ): Downloaded {
        val ledger = checkNotNull(databases.current.value) { "No database is open" }
        val binding = bound(ledger)
        val password = passwords[ledger.location] ?: throw CloudPasswordNeeded(ledger.location)
        val before = ledger.externalWriteLock
        // Nothing may be written between looking for changes and putting the other file in place.
        ledger.lockWrites(REPLACING)
        see(ledger.location) { it.copy(downloading = true) }
        var replaced = false
        try {
            val copies = copies(binding.account)
            val current = copies.files(binding.name).current()
            val wanted = copy ?: only(current)
            val here = ledger.mark()
            if (wanted.mark == here) {
                see(ledger.location) { it.copy(downloading = false) }
                note(ledger, binding, current)
                replaced = true
                return Downloaded(ledger)
            }
            if (here != binding.syncedMark && !discardChanges) throw ChangesNotInCloud()
            say(onProgress, Progress("Downloading from the cloud", DOWNLOAD_AT))
            val image = unpack(copies, wanted, password, onProgress)
            // One that the cloud holds as well isn't lost yet. The upload that deletes it there sets it aside.
            val losing = here != binding.syncedMark && current.none { it.mark == here }
            var kept: String? = null
            val opened =
                databases.replaceOpen {
                    // Another program may have saved to it during the download, which this one's lock doesn't stop.
                    if (!discardChanges) requireUnchanged(ledger.location, here)
                    if (losing) kept = setAsideOpenFile(ledger.location, binding.name)
                    say(onProgress, Progress("Writing the database", WRITE_AT))
                    store.replace(ledger.location, image)
                    bindings.save(binding.copy(agreed = agreedAt(ledger.location), behind = false))
                }
            replaced = true
            // With two in the cloud the other is still there, and it stays locked until an upload leaves one.
            note(opened, bound(opened), current)
            say(onProgress, Progress("Downloaded", 1f))
            return Downloaded(opened, kept)
        } finally {
            see(ledger.location) { it.copy(downloading = false) }
            if (!replaced) {
                if (before == null) ledger.unlockWrites() else ledger.lockWrites(before)
            }
        }
    }

    // Read from the file, as it is now that it is closed here.
    private suspend fun setAsideOpenFile(
        location: String,
        database: String,
    ): String {
        val [mark, image] = store.open(location).use { it.mark() to it.image() }
        return setAside.write(location, database, mark, image)
    }

    private suspend fun agreedAt(location: String): Agreed = store.open(location).use { agreed(it) }

    private suspend fun agreed(ledger: Ledger): Agreed = Agreed(ledger.mark(), ledger.lastChange(), clock.now().toEpochMilliseconds())

    private suspend fun Ledger.lastChange(): Long =
        database.read.ledgerQueries
            .lastChange()
            .awaitAsOne()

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
        if (!provider.isSignedIn()) {
            if (isUnattended()) throw NeedsPerson(NeedsPerson.What.SIGN_IN)
            provider.signIn()
        }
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
        say(onProgress, Progress("Decrypting", DECRYPT_AT))
        return withContext(dispatcher) { ArchiveCodec.unpack(bytes, password) }
    }

    private suspend fun fetch(
        copies: CloudCopies,
        copy: CloudCopy,
        location: String,
        password: String,
        onProgress: (Progress) -> Unit,
    ) {
        say(onProgress, Progress("Downloading from the cloud", DOWNLOAD_AT))
        val image = unpack(copies, copy, password, onProgress)
        say(onProgress, Progress("Writing the database", WRITE_AT))
        store.replace(location, image)
        say(onProgress, Progress("Downloaded", 1f))
    }

    private suspend fun push(
        ledger: Ledger,
        binding: CloudBinding,
        password: String,
        copies: CloudCopies,
        replacing: Set<String>,
        sameDatabase: Boolean,
        onProgress: (Progress) -> Unit,
    ): UploadResult {
        say(onProgress, Progress("Compacting the database", SNAPSHOT_AT))
        var mark: String
        var change: Long
        var image: ByteArray
        // The mark has to be the one that is inside the image, so a write in between means taking it again.
        do {
            mark = ledger.mark()
            change = ledger.lastChange()
            image = ledger.image()
        } while (ledger.mark() != mark)
        say(onProgress, Progress("Encrypting", ENCRYPT_AT))
        val packed = withContext(dispatcher) { ArchiveCodec.pack(image, password, compressionLevel) }
        // Looked at only now, as all of the above takes long enough for another device to upload.
        val files = copies.files(binding.name)
        val current = files.current()
        val unseen = current.filter { it.mark != mark && it.mark != binding.syncedMark && it.mark !in replacing }
        if (unseen.isNotEmpty()) return UploadResult.Refused(note(ledger, binding, current))
        val lost = current.filter { it.mark != mark && it.mark != binding.syncedMark }
        val kept =
            lost.mapNotNull { copy ->
                try {
                    val theirs = unpack(copies, copy, password, onProgress)
                    setAside.write(ledger.location, binding.name, copy.mark, theirs)
                } catch (wrong: ArchiveDecryptionException) {
                    // Writing over another database of this name, whose password nobody here may know.
                    if (sameDatabase) throw wrong
                    null
                }
            }
        say(onProgress, Progress("Uploading to the cloud", UPLOAD_AT))
        copies.upload(binding.name, mark, deviceName(), clock.now(), packed, files)
        val agreed = Agreed(mark, change, clock.now().toEpochMilliseconds())
        val synced = binding.copy(agreed = agreed, behind = false)
        bindings.save(synced)
        val after = note(ledger, synced, copies.files(binding.name).current())
        say(onProgress, Progress("Uploaded", 1f))
        return UploadResult.Uploaded(after, kept)
    }

    private suspend fun note(
        ledger: Ledger,
        binding: CloudBinding,
        current: List<CloudCopy>,
    ): Comparison {
        val here = ledger.mark()
        val standing = standing(here, binding.syncedMark, current.map { it.mark })
        // The same as the cloud, which this device hadn't heard: an upload whose answer got lost, say.
        val synced = if (standing == Standing.SAME && here != binding.syncedMark) agreed(ledger) else binding.agreed
        bindings.save(binding.copy(agreed = synced, behind = standing.locksWrites))
        // A look while a download is under way must not undo its lock.
        if (looks.value[ledger.location]?.downloading != true) {
            if (standing.locksWrites) ledger.lockWrites(NEWER_COPY) else ledger.unlockWrites()
        }
        see(ledger.location) { it.copy(copies = current, trouble = null) }
        return Comparison(standing, current)
    }
}

private fun say(
    onProgress: (Progress) -> Unit,
    progress: Progress,
) {
    logger.i { progress.detail }
    onProgress(progress)
}

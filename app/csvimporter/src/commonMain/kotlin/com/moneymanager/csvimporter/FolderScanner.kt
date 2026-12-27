package com.moneymanager.csvimporter

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.builtin.builtInStrategies
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.folderAccountForPath
import com.moneymanager.database.isSkippedFolderPath
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.Device
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.importengineapi.DownloadBatch
import com.moneymanager.importengineapi.Edit
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.FolderLink
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importer.ImportPreview
import com.moneymanager.importer.previewRequest
import com.moneymanager.importfilesource.ImportFileEntry
import com.moneymanager.importfilesource.ImportFileSource
import com.moneymanager.importfilesource.localfolder.LocalFolderImportFileSource
import com.moneymanager.remotestorage.googledrive.DriveImportFileSource
import com.moneymanager.remotestorage.googledrive.GoogleAccessTokenSource
import kotlin.time.Clock
import kotlin.time.Instant

data class ScanProblem(
    val path: String,
    val reason: String,
    /** Set when a person's answer lets the file be read. It is kept so that it needn't be fetched again. */
    val waiting: WaitingFile? = null,
)

/** A file that was fetched but not read, with the place it would be linked to. */
class WaitingFile internal constructor(
    val file: SourceFile,
    internal val link: FolderLink,
    /** What was made of it: which strategies to choose from, or why it can't be read. */
    val reading: FileReading,
)

class Replacement(
    /** The new version. */
    val source: SourceKey,
    val previousSource: Long,
    val previous: SourceKey,
    /** What was read of the new version, or null when it is [stored] already, from another place or time. */
    val file: FileBatch?,
    val stored: Long?,
)

/**
 * What folders, a person and connections bring, read and not saved. It is read-only until its preview is confirmed; the
 * caller can keep replaced sources after seeing the report.
 */
class FolderScan internal constructor(
    private val database: LedgerDatabase,
    private val request: ImportRequest,
    val problems: List<ScanProblem>,
) {
    /** When it was read, and by which device. */
    val time: ChangeStamp get() = request.time

    /** Whether saving this would do nothing at all. */
    val isEmpty: Boolean
        get() =
            with(request) {
                files.isEmpty() && downloads.isEmpty() && folderLinks.isEmpty() && edits.isEmpty() && decisions.isEmpty()
            }

    /** Only what brings these sources, without anything that a person changes. */
    fun only(sources: Set<SourceKey>): FolderScan =
        FolderScan(
            database,
            ImportRequest(
                request.files.filter { it.batch.source in sources },
                request.time,
                downloads = request.downloads.filter { it.batch.source in sources },
                folderLinks = request.folderLinks.filter { it.source in sources },
            ),
            emptyList(),
        )

    /** The files and downloads that this would save. */
    val files: List<FileBatch> get() = request.files
    val downloads: List<DownloadBatch> get() = request.downloads

    /** The files that are new or changed in folders, by the source each becomes, with where in the folder it is. */
    val places: List<Pair<SourceKey, String>> get() = request.folderLinks.map { it.source to it.path }

    /** Where in the folder the files are that this would save. */
    val paths: List<String> get() = request.folderLinks.map { it.path }

    /** The files that would take the place of a stored one, with the one each replaces. */
    suspend fun replacements(): List<Replacement> =
        request.folderLinks.mapNotNull { link ->
            val previous = link.previousSource ?: return@mapNotNull null
            val file = request.files.firstOrNull { it.batch.source == link.source }
            val stored =
                database.read.filesQueries
                    .fileByChecksum(link.source.value)
                    .awaitAsOneOrNull()
            // The same content at a new path replaces nothing.
            if (stored == previous) return@mapNotNull null
            val checksum =
                database.read.filesQueries
                    .sourceChecksum(previous)
                    .awaitAsOne()
            Replacement(link.source, previous, SourceKey(checksum), file, stored)
        }

    /** The files that are new or changed since the last scan. */
    val found: Set<SourceKey> get() = (request.files.map { it.batch.source } + request.folderLinks.map { it.source }).toSet()

    /** Previews it, [on] the database it was scanned from or on a copy of that one. */
    suspend fun preview(
        keepReplaced: Set<SourceKey> = emptySet(),
        on: LedgerDatabase = database,
    ): ImportPreview = on.previewRequest(request.copy(keepReplacedSources = keepReplaced))

    /**
     * This scan without the files that would take the place of one of [replaced], so that the others can be saved while a
     * person decides about these. The next scan sees them again.
     */
    suspend fun without(replaced: Set<SourceKey>): FolderScan {
        val ids =
            replaced
                .mapNotNull {
                    database.read.filesQueries
                        .fileByChecksum(it.value)
                        .awaitAsOneOrNull()
                }.toSet()
        val links = request.folderLinks.filterNot { it.previousSource in ids && it.source !in replaced }
        return only(links, unlinked(), request.downloads)
    }

    /** One for each file and download, for saving the others when one of them is refused. */
    fun itemByItem(): List<FolderScan> =
        request.folderLinks.map { only(listOf(it), emptyList(), emptyList()) } +
            unlinked().map { only(emptyList(), listOf(it), emptyList()) } +
            request.downloads.map { only(emptyList(), emptyList(), listOf(it)) }

    /** This with more in it. Two of one content are one source. */
    operator fun plus(other: FolderScan): FolderScan =
        FolderScan(
            database,
            request.copy(
                files = (request.files + other.request.files).distinctBy { it.batch.source },
                downloads = request.downloads + other.request.downloads,
                folderLinks = request.folderLinks + other.request.folderLinks,
            ),
            problems + other.problems,
        )

    /** With the file of [waiting] read as [read], so that it is added with the rest. */
    fun answered(
        waiting: WaitingFile,
        read: FileBatch,
    ): FolderScan =
        FolderScan(
            database,
            request.copy(
                files = (request.files + read).distinctBy { it.batch.source },
                folderLinks = request.folderLinks + waiting.link.copy(source = read.batch.source),
            ),
            problems.filterNot { it.waiting === waiting },
        )

    /** With what a person changes beside adding: saved with it, as one change. */
    fun changing(
        edits: List<Edit>,
        decisions: List<RequestDecision> = emptyList(),
    ): FolderScan = FolderScan(database, request.copy(edits = request.edits + edits, decisions = request.decisions + decisions), problems)

    /** Without the file or download whose source is [source]. */
    fun leaving(source: SourceKey): FolderScan =
        FolderScan(
            database,
            request.copy(
                files = request.files.filterNot { it.batch.source == source },
                downloads = request.downloads.filterNot { it.batch.source == source },
                folderLinks = request.folderLinks.filterNot { it.source == source },
            ),
            problems,
        )

    private fun unlinked(): List<FileBatch> {
        val linked = request.folderLinks.map { it.source }.toSet()
        return request.files.filterNot { it.batch.source in linked }
    }

    private fun only(
        links: List<FolderLink>,
        files: List<FileBatch>,
        downloads: List<DownloadBatch>,
    ): FolderScan {
        val linked = links.map { it.source }.toSet()
        val kept = request.files.filter { it.batch.source in linked } + files
        return FolderScan(database, request.copy(files = kept, downloads = downloads, folderLinks = links), problems)
    }

    companion object {
        /** What was brought without a folder. */
        fun of(
            database: LedgerDatabase,
            time: ChangeStamp,
            files: List<FileBatch> = emptyList(),
            downloads: List<DownloadBatch> = emptyList(),
        ): FolderScan = FolderScan(database, ImportRequest(files.distinctBy { it.batch.source }, time, downloads = downloads), emptyList())
    }
}

/** Looks in the folders that [device] can. Uses the same file-source backends for local folders, Android document trees and Google Drive. */
class FolderScanner(
    private val database: LedgerDatabase,
    private val local: suspend (String) -> ImportFileSource,
    private val drive: suspend (String) -> ImportFileSource,
    private val device: Device,
    private val clock: () -> Instant = { Clock.System.now() },
) {
    constructor(
        driveToken: GoogleAccessTokenSource,
        database: LedgerDatabase,
        device: Device,
        clock: () -> Instant = { Clock.System.now() },
    ) : this(
        database,
        { LocalFolderImportFileSource(it) },
        { ref ->
            if (!driveToken.isSignedInWithRequiredScopes()) driveToken.signIn()
            DriveImportFileSource(driveToken, ref)
        },
        device,
        clock,
    )

    /**
     * A file that couldn't be read is remembered, and isn't fetched or read again until it or the strategies change.
     * [again] looks at the files at those paths all the same.
     */
    suspend fun scanLocal(
        folder: Long,
        strategies: List<Strategy> = builtInStrategies,
        again: Set<String> = emptySet(),
        everything: Boolean = false,
    ): FolderScan {
        val root =
            requireNotNull(
                database.read.importFoldersQueries
                    .localFoldersForDevice(device.installation)
                    .awaitAsList()
                    .firstOrNull { it.id == folder },
            )
        return scan(folder, root.path, strategies, clock(), true, local, again, everything)
    }

    suspend fun scanDrive(
        folder: Long,
        strategies: List<Strategy> = builtInStrategies,
        again: Set<String> = emptySet(),
        everything: Boolean = false,
    ): FolderScan {
        val root =
            requireNotNull(
                database.read.importFoldersQueries
                    .driveFolders()
                    .awaitAsList()
                    .firstOrNull { it.id == folder },
            )
        return scan(folder, root.drive_id, strategies, clock(), false, drive, again, everything)
    }

    private suspend fun scan(
        folder: Long,
        root: String,
        strategies: List<Strategy>,
        time: Instant,
        localFolder: Boolean,
        open: suspend (String) -> ImportFileSource,
        again: Set<String>,
        everything: Boolean,
    ): FolderScan {
        val walk = Walk(folder, localFolder, open, strategies, time, again, everything)
        walk.visit(root, "")
        walk.forgetWhatIsGone()
        return FolderScan(
            database,
            ImportRequest(walk.files.values.toList(), ChangeStamp(time, device), folderLinks = walk.links),
            walk.problems,
        )
    }

    private inner class Walk(
        val folder: Long,
        val localFolder: Boolean,
        val open: suspend (String) -> ImportFileSource,
        val strategies: List<Strategy>,
        val time: Instant,
        val again: Set<String>,
        /** Every file is fetched, also one that hasn't changed or couldn't be read before. */
        val everything: Boolean,
    ) {
        private val strategiesRead = strategies.map { StrategyJson.write(it) }.sorted().joinToString("\n")
        private val seen = mutableSetOf<String>()
        private var failed = false
        val files = linkedMapOf<SourceKey, FileBatch>()
        val links = mutableListOf<FolderLink>()
        val problems = mutableListOf<ScanProblem>()
        private val visited = mutableSetOf<String>()

        suspend fun visit(
            ref: String,
            parent: String,
        ) {
            if (!visited.add(ref) || database.isSkippedFolderPath(folder, parent)) return
            val source = open(ref)
            for (entry in source.list()) {
                if (fileKindOf(entry.name) == null) continue
                val path = child(parent, entry.name)
                if (!database.isSkippedFolderPath(folder, path)) {
                    keepingOn(path) { read(source, entry, path) }
                }
            }
            for (subfolder in source.listSubfolders()) {
                val path = child(parent, subfolder.name)
                keepingOn(path) { visit(subfolder.ref, path) }
            }
        }

        // One file or folder that fails to be fetched or read never stops the rest.
        private suspend fun keepingOn(
            path: String,
            block: suspend () -> Unit,
        ) {
            runCatchingCancellable { block() }.onFailure {
                failed = true
                problems += ScanProblem(path, it.message ?: "It can't be read")
            }
        }

        private suspend fun read(
            source: ImportFileSource,
            entry: ImportFileEntry,
            path: String,
        ) {
            val key = if (localFolder) path else entry.ref
            val folders = database.read.importFoldersQueries
            seen += key
            val old = folders.folderFile(folder, key).awaitAsOneOrNull()
            val previous = old?.let { folders.folderFileSource(it.id).awaitAsOneOrNull() }
            val remoteVersion = entry.remoteContentHash?.let { "remote:$it" }
            val looked = old.takeUnless { everything }
            if (looked != null && previous != null && remoteVersion != null) {
                if (remoteVersion == looked.version && hasReading(previous)) {
                    if (looked.path != path) {
                        val checksum =
                            database.read.filesQueries
                                .sourceChecksum(previous)
                                .awaitAsOne()
                        links += FolderLink(folder, key, path, remoteVersion, SourceKey(checksum), looked.version, previous)
                    }
                    return
                }
            }
            val account =
                database
                    .folderAccountForPath(folder, path)
                    ?.let {
                        database.read.entitiesQueries
                            .entityName(it)
                            .awaitAsOne()
                    }
            // The name counts too, as a strategy may recognise a file by it.
            val readers = fileChecksum("$strategiesRead\n$account\n${entry.name}".encodeToByteArray())
            val unreadable =
                folders
                    .notAddedFile(folder, key)
                    .awaitAsOneOrNull()
                    ?.takeIf { !everything && it.readers == readers && path !in again }
                    // Added by hand since, with a strategy picked: it has a reading, so it is looked at again.
                    ?.takeUnless {
                        database.read.filesQueries
                            .fileByChecksum(it.checksum)
                            .awaitAsOneOrNull()
                            ?.let { s -> hasReading(s) } == true
                    }
            if (unreadable != null && remoteVersion == unreadable.version) {
                problems += ScanProblem(path, unreadable.reason)
                return
            }
            // Its source was erased, so this version of it stays away without even being fetched.
            val erased = old != null && previous == null
            if (erased && remoteVersion == old.version) return
            val bytes = source.download(entry.ref)
            val checksum = fileChecksum(bytes)
            val version = remoteVersion ?: "sha256:$checksum"
            val identity = SourceKey(checksum)
            val known =
                database.read.filesQueries
                    .fileByChecksum(checksum)
                    .awaitAsOneOrNull()
            // The erased content may also be here under another name. Added again by hand, it is known and only linked.
            if (known == null && folders.erasedFolderVersion(version).awaitAsOne()) return
            val unread = known == null || !hasReading(known)
            // A file on a disk has no version but its bytes, so it is opened and not read. Unless it was added since.
            if (unread && version == unreadable?.version) {
                problems += ScanProblem(path, unreadable.reason)
                return
            }
            if (unread) {
                if (identity !in files) {
                    val chosen = account?.let { AccountRecord(listOf(Fact(it)), emptyList()) }
                    val sourceFile = SourceFile(entry.name, bytes, chosen)
                    val reading = readFile(sourceFile, time, strategies).askingForAccount(chosen)
                    if (reading is FileReading.Read) {
                        files[identity] = reading.file
                    } else {
                        val link = FolderLink(folder, key, path, version, identity, old?.version, previous)
                        remember(key, path, version, checksum, readers, reading.whyNot())
                        problems += ScanProblem(path, reading.whyNot(), WaitingFile(sourceFile, link, reading))
                        return
                    }
                }
            }
            if (old?.version != version || previous != known || old.path != path) {
                links += FolderLink(folder, key, path, version, identity, old?.version, previous)
            }
        }

        private suspend fun remember(
            key: String,
            path: String,
            version: String,
            checksum: String,
            readers: String,
            reason: String,
        ) {
            val foldersReads = database.read.importFoldersQueries
            val foldersWrites = database.write.importFoldersQueries
            database.transaction {
                val old = foldersReads.notAddedFile(folder, key).awaitAsOneOrNull()
                val now = listOf(path, version, checksum, readers, reason)
                if (old?.let { listOf(it.path, it.version, it.checksum, it.readers, it.reason) } != now) {
                    foldersWrites.rememberNotAdded(folder, key, path, version, checksum, readers, reason)
                    database.write.ledgerQueries.renewMark()
                }
            }
        }

        /** A file that was left out, or isn't there any more, is no longer one that waits. */
        suspend fun forgetWhatIsGone() {
            // Not after a failure: what couldn't be listed may well be there.
            if (failed) return
            database.transaction {
                val foldersReads = database.read.importFoldersQueries
                val foldersWrites = database.write.importFoldersQueries
                val gone = foldersReads.notAdded(folder).awaitAsList().filter { it.file_key !in seen }
                gone.forEach { foldersWrites.forgetNotAdded(folder, it.file_key) }
                if (gone.isNotEmpty()) database.write.ledgerQueries.renewMark()
            }
        }

        private suspend fun hasReading(source: Long): Boolean =
            database.read.filesQueries
                .readingIdentity(source)
                .awaitAsOneOrNull() != null ||
                database.read.sourceLifecycleQueries
                    .isSourceRemoved(source)
                    .awaitAsOne()
    }
}

/** Where the files are inside [root], which [open] opens. Nothing is fetched. */
suspend fun pathsInside(
    root: String,
    open: suspend (String) -> ImportFileSource,
): Set<String> {
    val paths = mutableSetOf<String>()
    val visited = mutableSetOf<String>()

    suspend fun visit(
        ref: String,
        parent: String,
    ) {
        if (!visited.add(ref)) return
        val source = open(ref)
        source.list().forEach { paths += child(parent, it.name) }
        source.listSubfolders().forEach { visit(it.ref, child(parent, it.name)) }
    }
    visit(root, "")
    return paths
}

/** Why a file that wasn't read wasn't, in words for a person. */
fun FileReading.whyNot(): String =
    when (this) {
        is FileReading.Read -> error("It was read")
        is FileReading.CannotRead -> reason
        FileReading.NotRecognised -> "No strategy fits this file"
        is FileReading.Several -> "Several strategies fit: ${strategies.joinToString()}"
    }

private fun child(
    parent: String,
    name: String,
): String = if (parent.isEmpty()) name else "$parent/$name"

/** Where browsing Google Drive starts: a person's own files, and what others gave them. */
const val MY_DRIVE: String = DriveImportFileSource.ROOT_FOLDER_ID
const val SHARED_WITH_ME: String = DriveImportFileSource.SHARED_WITH_ME_FOLDER_ID

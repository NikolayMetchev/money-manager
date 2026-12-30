package com.moneymanager.csvimporter

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import co.touchlab.kermit.Logger
import com.moneymanager.builtin.builtInStrategies
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.folderAccountForPath
import com.moneymanager.database.isSkippedFolderPath
import com.moneymanager.database.sourcePath
import com.moneymanager.database.sql.schema.sources.Import_folder_file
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
import com.moneymanager.importer.forgetNotAddedBut
import com.moneymanager.importer.previewRequest
import com.moneymanager.importer.rememberNotAdded
import com.moneymanager.importfilesource.ImportFileEntry
import com.moneymanager.importfilesource.ImportFileSource
import com.moneymanager.importfilesource.localfolder.LocalFolderImportFileSource
import com.moneymanager.pdf.PdfReadStep
import com.moneymanager.remotestorage.googledrive.DriveImportFileSource
import com.moneymanager.remotestorage.googledrive.GoogleAccessTokenSource
import com.moneymanager.tasks.Progress
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.time.TimeSource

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
    /** The sources that were brought without a folder, which stay whatever a folder's copy of them becomes. */
    private val byHand: Set<SourceKey> = emptySet(),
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

    /**
     * This with more in it. Two of one content are one source. What [other] says of a file of a folder or of a source
     * takes the place of what this said, as it was read later.
     */
    operator fun plus(other: FolderScan): FolderScan {
        val seen =
            other.request.folderLinks
                .map { it.folder to it.fileKey }
                .toSet()
        val [replaced, kept] = request.folderLinks.partition { it.folder to it.fileKey in seen }
        val links = kept + other.request.folderLinks
        // What was read of a content that its file no longer has goes with it.
        val gone = replaced.map { it.source }.toSet() - links.map { it.source }.toSet() - byHand - other.byHand
        return FolderScan(
            database,
            request.copy(
                files = (other.request.files + request.files.filterNot { it.batch.source in gone }).distinctBy { it.batch.source },
                downloads = (other.request.downloads + request.downloads).distinctBy { it.batch.source },
                folderLinks = links,
            ),
            (problems + other.problems).distinct(),
            byHand + other.byHand,
        )
    }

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
            byHand,
        )

    /** With what a person changes beside adding: saved with it, as one change. */
    fun changing(
        edits: List<Edit>,
        decisions: List<RequestDecision> = emptyList(),
    ): FolderScan =
        FolderScan(database, request.copy(edits = request.edits + edits, decisions = request.decisions + decisions), problems, byHand)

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
            byHand,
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
        return FolderScan(database, request.copy(files = kept, downloads = downloads, folderLinks = links), problems, byHand)
    }

    companion object {
        /** What was brought without a folder. */
        fun of(
            database: LedgerDatabase,
            time: ChangeStamp,
            files: List<FileBatch> = emptyList(),
            downloads: List<DownloadBatch> = emptyList(),
        ): FolderScan {
            val request = ImportRequest(files.distinctBy { it.batch.source }, time, downloads = downloads)
            return FolderScan(database, request, emptyList(), files.map { it.batch.source }.toSet())
        }
    }
}

private val logger = Logger.withTag("FolderScanner")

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
        progress: (Progress) -> Unit = {},
    ): FolderScan {
        val root =
            requireNotNull(
                database.read.importFoldersQueries
                    .localFoldersForDevice(device.installation)
                    .awaitAsList()
                    .firstOrNull { it.id == folder },
            )
        return scan(Walk(folder, true, root.path, local, strategies, clock(), again, everything, progress), root.path)
    }

    suspend fun scanDrive(
        folder: Long,
        strategies: List<Strategy> = builtInStrategies,
        again: Set<String> = emptySet(),
        everything: Boolean = false,
        progress: (Progress) -> Unit = {},
    ): FolderScan {
        val root =
            requireNotNull(
                database.read.importFoldersQueries
                    .driveFolders()
                    .awaitAsList()
                    .firstOrNull { it.id == folder },
            )
        return scan(Walk(folder, false, root.name, drive, strategies, clock(), again, everything, progress), root.drive_id)
    }

    private suspend fun scan(
        walk: Walk,
        root: String,
    ): FolderScan {
        walk.look(root)
        walk.forgetWhatIsGone()
        return FolderScan(
            database,
            ImportRequest(walk.files.values.toList(), ChangeStamp(walk.time, device), folderLinks = walk.links),
            walk.problems,
        )
    }

    /** What listing a folder found. */
    private sealed interface Listed {
        class File(
            val source: ImportFileSource,
            val entry: ImportFileEntry,
            val path: String,
        ) : Listed

        class Failed(
            val path: String,
            val why: Throwable,
        ) : Listed
    }

    private inner class Walk(
        val folder: Long,
        val localFolder: Boolean,
        val location: String,
        val open: suspend (String) -> ImportFileSource,
        val strategies: List<Strategy>,
        val time: Instant,
        val again: Set<String>,
        /** Every file is fetched, also one that hasn't changed or couldn't be read before. */
        val everything: Boolean,
        val progress: (Progress) -> Unit,
    ) {
        private val strategiesRead = strategies.map { StrategyJson.write(it) }.sorted().joinToString("\n")
        private val seen = mutableSetOf<String>()
        private var failed = false
        val files = linkedMapOf<SourceKey, FileBatch>()
        val links = mutableListOf<FolderLink>()
        val problems = mutableListOf<ScanProblem>()
        private val visited = mutableSetOf<String>()

        /** Guards what folders and files that are looked at together share: [visited] and the counts. */
        private val lock = Mutex()
        private var listed = 0
        private var fetched = 0
        private val inFlight = mutableListOf<InFlight>()

        /**
         * Lists every folder, then fetches and reads every file, many at once. What each file brings is applied in the order
         * that they were listed, so that the result doesn't depend on which arrived first.
         */
        suspend fun look(root: String) {
            progress(Progress("Listing files"))
            val found = list(root, "")
            val total = found.count { it is Listed.File }
            coroutineScope {
                found
                    .map { item ->
                        when (item) {
                            is Listed.Failed -> CompletableDeferred(failure(item.path, item.why))
                            is Listed.File -> async { fetch(item, total) }
                        }
                    }.forEach { it.await().invoke() }
            }
        }

        // One file or folder that fails to be fetched or read never stops the rest.
        private suspend fun list(
            ref: String,
            parent: String,
        ): List<Listed> {
            val first = lock.withLock { visited.add(ref) }
            if (!first || database.isSkippedFolderPath(folder, parent)) return emptyList()
            val source = open(ref)
            val started = TimeSource.Monotonic.markNow()
            val here =
                source.list().filter { fileKindOf(it.name) != null }.mapNotNull { entry ->
                    val path = child(parent, entry.name)
                    Listed.File(source, entry, path).takeUnless { database.isSkippedFolderPath(folder, path) }
                }
            logger.i { "Listed '${parent.ifEmpty { "/" }}' in ${started.elapsedNow()}: ${here.size} file(s)" }
            lock.withLock {
                listed += here.size
                progress(Progress("Listing files: $listed found"))
            }
            val inside =
                coroutineScope {
                    source
                        .listSubfolders()
                        .map { subfolder ->
                            val path = child(parent, subfolder.name)
                            async {
                                runCatchingCancellable { list(subfolder.ref, path) }
                                    .getOrElse { listOf(Listed.Failed(path, it)) }
                            }
                        }.awaitAll()
                }
            return here + inside.flatten()
        }

        private suspend fun fetch(
            file: Listed.File,
            total: Int,
        ): Apply {
            val key = if (localFolder) file.path else file.entry.ref
            // Named while it is read, as one scan can take minutes and the count stands still meanwhile.
            val current = InFlight(sourcePath(location, file.path))
            lock.withLock {
                inFlight += current
                say(total)
            }
            val now: suspend (Phase, String, Float) -> Unit = { phase, what, done ->
                lock.withLock {
                    current.phase = phase
                    current.what = what
                    current.done = done
                    say(total)
                }
            }
            val apply =
                runCatchingCancellable { read(file.source, file.entry, file.path, key, now) }.getOrElse { why ->
                    val failed = failure(file.path, why)
                    val marked: Apply = {
                        seen += key
                        failed()
                    }
                    marked
                }
            lock.withLock {
                fetched++
                inFlight -= current
                say(total)
            }
            return apply
        }

        /**
         * Names the file that is furthest on, which is the one being worked on where they wait for a turn, and counts
         * what the others are doing. A file in hand counts for as much of a file as is done of it.
         */
        private fun say(total: Int) {
            val furthest = inFlight.maxByOrNull { it.done }
            val others =
                inFlight
                    .filter { it !== furthest }
                    .groupingBy { it.phase }
                    .eachCount()
                    .entries
                    .sortedBy { it.key }
                    .joinToString { [phase, count] -> "$count ${phase.says}" }
            val detail =
                buildString {
                    append("$fetched of $total files")
                    furthest?.let { append(" · ${it.name}: ${it.what}") }
                    if (others.isNotEmpty()) append(" · also $others")
                }
            val done = fetched + inFlight.sumOf { it.done.toDouble() }.toFloat()
            val fraction = if (total > 0) (done / total).coerceIn(0f, 1f) else null
            progress(Progress(detail, fraction, fetched, total))
        }

        private fun failure(
            path: String,
            why: Throwable,
        ): Apply =
            {
                failed = true
                problems += ScanProblem(path, why.message ?: "It can't be read")
            }

        /** What there is to do for a file that the listing shows to be as it was, or null if it has to be fetched. */
        private suspend fun unchanged(
            looked: Import_folder_file?,
            previous: Long?,
            remoteVersion: String?,
            path: String,
            key: String,
        ): Apply? {
            if (looked == null || previous == null || remoteVersion == null) return null
            if (remoteVersion != looked.version || !hasReading(previous)) return null
            if (looked.path == path) return { seen += key }
            val checksum =
                database.read.filesQueries
                    .sourceChecksum(previous)
                    .awaitAsOne()
            val moved = FolderLink(folder, key, path, remoteVersion, SourceKey(checksum), looked.version, previous)
            return {
                seen += key
                links += moved
            }
        }

        /** Fetches and reads one file, without changing anything: that is done by what it returns. */
        private suspend fun read(
            source: ImportFileSource,
            entry: ImportFileEntry,
            path: String,
            key: String,
            now: suspend (Phase, String, Float) -> Unit,
        ): Apply {
            val folders = database.read.importFoldersQueries
            val old = folders.folderFile(folder, key).awaitAsOneOrNull()
            val previous = old?.let { folders.folderFileSource(it.id).awaitAsOneOrNull() }
            val remoteVersion = entry.remoteContentHash?.let { "remote:$it" }
            unchanged(old.takeUnless { everything }, previous, remoteVersion, path, key)?.let { return it }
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
            val stillUnreadable: Apply = {
                seen += key
                problems += ScanProblem(path, checkNotNull(unreadable).reason)
            }
            if (unreadable != null && remoteVersion == unreadable.version) return stillUnreadable
            // Its source was erased, so this version of it stays away without even being fetched.
            val erased = old != null && previous == null
            if (erased && remoteVersion == old.version) return { seen += key }
            val downloadStarted = TimeSource.Monotonic.markNow()
            val fetching = if (localFolder) Phase.OPENING else Phase.DOWNLOADING
            now(fetching, fetching.says, 0f)
            val bytes = source.download(entry.ref)
            logger.i { "Fetched $path: ${bytes.size} bytes in ${downloadStarted.elapsedNow()}" }
            val checksum = fileChecksum(bytes)
            val version = remoteVersion ?: "sha256:$checksum"
            val identity = SourceKey(checksum)
            val known =
                database.read.filesQueries
                    .fileByChecksum(checksum)
                    .awaitAsOneOrNull()
            // The erased content may also be here under another name. Added again by hand, it is known and only linked.
            if (known == null && folders.erasedFolderVersion(version).awaitAsOne()) return { seen += key }
            val unread = known == null || !hasReading(known)
            // A file on a disk has no version but its bytes, so it is opened and not read. Unless it was added since.
            if (unread && version == unreadable?.version) return stillUnreadable
            val chosen = account?.let { AccountRecord(listOf(Fact(it)), emptyList()) }
            val sourceFile = SourceFile(sourcePath(location, path), bytes, chosen)
            val readStarted = TimeSource.Monotonic.markNow()
            val reading =
                if (unread) {
                    now(Phase.PARSING, Phase.PARSING.says, FETCHED)
                    val onStep: suspend (PdfReadStep) -> Unit = { step ->
                        val phase = if (step is PdfReadStep.Scanning) Phase.SCANNING else Phase.PARSING
                        now(phase, step.says(), FETCHED + (1 - FETCHED) * step.done)
                    }
                    readFile(sourceFile, time, strategies, onStep = onStep).askingForAccount(chosen)
                } else {
                    null
                }
            if (reading != null) {
                val outcome = if (reading is FileReading.Read) "read" else reading.whyNot()
                // The time includes waiting for a turn: files are read side by side.
                logger.i { "Read $path: $outcome, ${readStarted.elapsedNow()} after it was ready" }
            }
            val changed = old?.version != version || previous != known || old.path != path
            return apply@{
                seen += key
                // Two of one content are one source, which the first of them brings.
                if (reading != null && identity !in files) {
                    if (reading is FileReading.Read) {
                        files[identity] = reading.file
                    } else {
                        val link = FolderLink(folder, key, path, version, identity, old?.version, previous)
                        remember(key, path, version, checksum, readers, reading.whyNot())
                        problems += ScanProblem(path, reading.whyNot(), WaitingFile(sourceFile, link, reading))
                        return@apply
                    }
                }
                if (changed) links += FolderLink(folder, key, path, version, identity, old?.version, previous)
            }
        }

        private suspend fun remember(
            key: String,
            path: String,
            version: String,
            checksum: String,
            readers: String,
            reason: String,
        ) = database.rememberNotAdded(folder, key, path, version, checksum, readers, reason)

        /** A file that was left out, or isn't there any more, is no longer one that waits. */
        suspend fun forgetWhatIsGone() {
            // Not after a failure: what couldn't be listed may well be there.
            if (failed) return
            database.forgetNotAddedBut(folder, seen)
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

/** What is being done with a file, in the order that it is done in. */
private enum class Phase(
    val says: String,
) {
    CHECKING("checking"),
    OPENING("opening"),
    DOWNLOADING("downloading"),
    PARSING("parsing"),
    SCANNING("OCR scanning"),
}

/** A file that is being looked at: what is being done with it, and how much of it is done, from 0 to 1. */
private class InFlight(
    val name: String,
) {
    var phase = Phase.CHECKING
    var what = phase.says
    var done = 0f
}

/** The share of a file that fetching it is shown as. */
private const val FETCHED = 0.2f

/** Changes a scan by what one file or folder brought. */
private typealias Apply = suspend () -> Unit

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

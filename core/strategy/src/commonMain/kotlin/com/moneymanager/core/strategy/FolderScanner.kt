package com.moneymanager.core.strategy

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.core.db.folderAccountForPath
import com.moneymanager.core.db.isSkippedFolderPath
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.engine.FileBatch
import com.moneymanager.core.engine.FolderLink
import com.moneymanager.core.engine.ImportPreview
import com.moneymanager.core.engine.ImportRequest
import com.moneymanager.core.engine.previewRequest
import com.moneymanager.core.model.AccountRecord
import com.moneymanager.core.model.ChangeStamp
import com.moneymanager.core.model.Device
import com.moneymanager.core.model.Fact
import com.moneymanager.core.model.SourceKey
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.importfilesource.localfolder.LocalFolderImportFileSource
import com.moneymanager.importfilesource.source.ImportFileEntry
import com.moneymanager.importfilesource.source.ImportFileSource
import com.moneymanager.remotestorage.googledrive.DriveImportFileSource
import com.moneymanager.remotestorage.googledrive.GoogleAccessTokenSource
import kotlin.time.Clock
import kotlin.time.Instant

data class ScanProblem(
    val path: String,
    val reason: String,
)

class Replacement(
    val previousSource: Long,
    val previous: SourceKey,
    /** What was read of the new version, or null when it is [stored] already, from another place or time. */
    val file: FileBatch?,
    val stored: Long?,
)

/** A scan is read-only until its preview is confirmed; the caller can keep replaced sources after seeing the report. */
class FolderScan internal constructor(
    private val database: MoneyManagerDatabase,
    private val request: ImportRequest,
    val problems: List<ScanProblem>,
) {
    /** Where in the folder the files are that this would save. */
    val paths: List<String> get() = request.folderLinks.map { it.path }

    /** The files that would take the place of a stored one, with the one each replaces. */
    suspend fun replacements(): List<Replacement> =
        request.folderLinks.mapNotNull { link ->
            val previous = link.previousSource ?: return@mapNotNull null
            val file = request.files.firstOrNull { it.batch.source == link.source }
            val stored = database.filesQueries.fileByChecksum(link.source.value).awaitAsOneOrNull()
            // The same content at a new path replaces nothing.
            if (stored == previous) return@mapNotNull null
            val checksum = database.filesQueries.sourceChecksum(previous).awaitAsOne()
            Replacement(previous, SourceKey(checksum), file, stored)
        }

    /** The files that are new or changed since the last scan. */
    val found: Set<SourceKey> get() = (request.files.map { it.batch.source } + request.folderLinks.map { it.source }).toSet()

    suspend fun preview(keepReplaced: Set<SourceKey> = emptySet()): ImportPreview =
        database.previewRequest(request.copy(keepReplacedSources = keepReplaced))

    /**
     * This scan without the files that would take the place of one of [replaced], so that the others can be saved while a
     * person decides about these. The next scan sees them again.
     */
    suspend fun without(replaced: Set<SourceKey>): FolderScan {
        val ids = replaced.mapNotNull { database.filesQueries.fileByChecksum(it.value).awaitAsOneOrNull() }.toSet()
        return only(request.folderLinks.filterNot { it.previousSource in ids && it.source !in replaced })
    }

    /** One scan for each file, for saving the others when one of them is refused. */
    fun fileByFile(): List<FolderScan> = request.folderLinks.map { only(listOf(it)) }

    private fun only(links: List<FolderLink>): FolderScan {
        val linked = links.map { it.source }.toSet()
        val files = request.files.filter { it.batch.source in linked }
        return FolderScan(database, request.copy(files = files, folderLinks = links), problems)
    }
}

/** Looks in the folders that [device] can. Uses the same file-source backends for local folders, Android document trees and Google Drive. */
class FolderScanner(
    private val database: MoneyManagerDatabase,
    private val local: suspend (String) -> ImportFileSource,
    private val drive: suspend (String) -> ImportFileSource,
    private val device: Device,
    private val clock: () -> Instant = { Clock.System.now() },
) {
    @Suppress("unused") // Production folder scanning uses the concrete local and Drive providers.
    constructor(
        driveToken: GoogleAccessTokenSource,
        database: MoneyManagerDatabase,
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

    suspend fun scanLocal(
        folder: Long,
        strategies: List<Strategy> = builtInStrategies,
    ): FolderScan {
        val root =
            requireNotNull(
                database.importFoldersQueries
                    .localFoldersForDevice(device.installation)
                    .awaitAsList()
                    .firstOrNull { it.id == folder },
            )
        return scan(folder, root.path, strategies, clock(), true, local)
    }

    suspend fun scanDrive(
        folder: Long,
        strategies: List<Strategy> = builtInStrategies,
    ): FolderScan {
        val root =
            requireNotNull(
                database.importFoldersQueries
                    .driveFolders()
                    .awaitAsList()
                    .firstOrNull { it.id == folder },
            )
        return scan(folder, root.drive_id, strategies, clock(), false, drive)
    }

    private suspend fun scan(
        folder: Long,
        root: String,
        strategies: List<Strategy>,
        time: Instant,
        localFolder: Boolean,
        open: suspend (String) -> ImportFileSource,
    ): FolderScan {
        val walk = Walk(folder, localFolder, open, strategies, time)
        walk.visit(root, "")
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
    ) {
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
                problems += ScanProblem(path, it.message ?: "It can't be read")
            }
        }

        private suspend fun read(
            source: ImportFileSource,
            entry: ImportFileEntry,
            path: String,
        ) {
            val key = if (localFolder) path else entry.ref
            val folders = database.importFoldersQueries
            val old = folders.folderFile(folder, key).awaitAsOneOrNull()
            val previous = old?.let { folders.folderFileSource(it.id).awaitAsOneOrNull() }
            val remoteVersion = entry.remoteContentHash?.let { "remote:$it" }
            if (old != null && previous != null && remoteVersion != null) {
                if (remoteVersion == old.version && hasReading(previous)) {
                    if (old.path != path) {
                        val checksum = database.filesQueries.sourceChecksum(previous).awaitAsOne()
                        links += FolderLink(folder, key, path, remoteVersion, SourceKey(checksum), old.version, previous)
                    }
                    return
                }
            }
            val bytes = source.download(entry.ref)
            val checksum = fileChecksum(bytes)
            val version = remoteVersion ?: "sha256:$checksum"
            val identity = SourceKey(checksum)
            val known = database.filesQueries.fileByChecksum(checksum).awaitAsOneOrNull()
            if (known == null || !hasReading(known)) {
                if (identity !in files) {
                    val account =
                        database.folderAccountForPath(folder, path)?.let { id ->
                            val name = database.entitiesQueries.entityName(id).awaitAsOne()
                            AccountRecord(listOf(Fact(name)), emptyList())
                        }
                    when (val reading = readFile(SourceFile(entry.name, bytes, account), time, strategies)) {
                        is FileReading.Read -> {
                            files[identity] = reading.file
                        }

                        is FileReading.CannotRead -> {
                            problems += ScanProblem(path, reading.reason)
                            return
                        }

                        FileReading.NotRecognised -> {
                            problems += ScanProblem(path, "No strategy fits this file")
                            return
                        }

                        is FileReading.Several -> {
                            problems += ScanProblem(path, "Several strategies fit: ${reading.strategies.joinToString()}")
                            return
                        }
                    }
                }
            }
            if (old?.version != version || previous != known || old.path != path) {
                links += FolderLink(folder, key, path, version, identity, old?.version, previous)
            }
        }

        private suspend fun hasReading(source: Long): Boolean =
            database.filesQueries.readingIdentity(source).awaitAsOneOrNull() != null ||
                database.sourceLifecycleQueries.isSourceRemoved(source).awaitAsOne()
    }
}

private fun child(
    parent: String,
    name: String,
): String = if (parent.isEmpty()) name else "$parent/$name"

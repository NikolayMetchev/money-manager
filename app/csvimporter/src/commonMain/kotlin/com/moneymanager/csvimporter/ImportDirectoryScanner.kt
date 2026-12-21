@file:Suppress("UnusedSymbol") // Kotlin Multiplatform usages are outside the inspection module.

package com.moneymanager.csvimporter

import co.touchlab.kermit.Logger
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.csvstrategy.CsvImportStrategy
import com.moneymanager.domain.model.importFileKind
import com.moneymanager.domain.model.importdirectory.ImportDirectory
import com.moneymanager.domain.model.importdirectory.ImportDirectoryFile
import com.moneymanager.domain.repository.CsvImportReadRepository
import com.moneymanager.domain.repository.ImportDirectoryReadRepository
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.importengineapi.deleteCsvImport
import com.moneymanager.importengineapi.forgetDirectoryFile
import com.moneymanager.importengineapi.recordDirectoryFileImported
import com.moneymanager.importengineapi.renameCsvImport
import com.moneymanager.importfilesource.source.ImportFileEntry
import com.moneymanager.importfilesource.source.ImportFileSource
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Instant

private val scanLogger = Logger.withTag("ImportDirectoryScanner")

/** True if [fileName] is an importable file (.csv/.qif/.ofx/.xlsx/.pdf). Used by directory discovery. */
internal fun isSupportedImportFile(fileName: String): Boolean = importFileKind(fileName) != null

/**
 * Scans one configured [directory]: lists its files and DOWNLOADS new/changed **supported** files
 * (.csv → CSV staging, .qif and .ofx → CSV staging of their transactions, .xlsx → CSV staging of its first worksheet, .pdf → CSV staging
 * of its text lines) into the Imports section. Unsupported files are skipped without downloading. Excel
 * (Apache POI) and PDF (pdfium) parsing are JVM-only; elsewhere such a file is recorded as a per-file scan
 * failure rather than crashing the scan. It does NOT apply a strategy — the user runs the existing "Import All".
 * Change detection: a matching server-provided content hash (e.g. Drive md5Checksum) skips the download
 * entirely, including for a file moved, copied or renamed from another tracked folder; otherwise the file is
 * downloaded and sha256-confirmed. A changed file produces a fresh staging row; a bad file is recorded as a failure and does not abort the scan.
 *
 * A file the folder no longer lists is forgotten. When it was the only tracked copy of its import, an import never
 * applied is deleted with it, and an applied one keeps the file: a re-import reads its account from this folder (see
 * [ImportDirectory.accountId]).
 *
 * Every file is scanned in its own coroutine on [ioDispatcher], so downloads run concurrently. The
 * engine doesn't serialize writes itself, so every database step holds [dbLock]; callers scanning
 * several directories at once must share one lock between them.
 */
@Suppress("LongParameterList")
suspend fun scanImportDirectory(
    directory: ImportDirectory,
    fileSource: ImportFileSource,
    importDirectoryRepository: ImportDirectoryReadRepository,
    csvImportRepository: CsvImportReadRepository,
    importEngine: ImportEngine,
    dbLock: Mutex = Mutex(),
    strategies: List<CsvImportStrategy> = emptyList(),
    onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
): ScanResult {
    val entries = fileSource.list()
    val context =
        ScanContext(directory, fileSource, importDirectoryRepository, csvImportRepository, importEngine, dbLock, strategies)
    val progressLock = Mutex()
    var done = 0
    onProgress(0, entries.size)

    val outcomes =
        coroutineScope {
            entries
                .map { entry ->
                    async(ioDispatcher) {
                        context.scanFile(entry).also { progressLock.withLock { onProgress(++done, entries.size) } }
                    }
                }.awaitAll()
        }

    val removed = context.forgetVanishedFiles(entries.mapTo(mutableSetOf()) { it.ref })
    val failures = outcomes.filterIsInstance<FileOutcome.Failed>().map { it.message }
    return ScanResult(
        filesDownloaded = outcomes.count { it == FileOutcome.Downloaded },
        filesUnchanged = outcomes.count { it == FileOutcome.Unchanged },
        filesSkipped = outcomes.count { it == FileOutcome.Skipped },
        filesFailed = failures.size,
        filesRemoved = removed,
        failures = failures,
    )
}

private sealed interface FileOutcome {
    data object Downloaded : FileOutcome

    data object Unchanged : FileOutcome

    data object Skipped : FileOutcome

    data class Failed(
        val message: String,
    ) : FileOutcome
}

private class ScanContext(
    val directory: ImportDirectory,
    val fileSource: ImportFileSource,
    val importDirectoryRepository: ImportDirectoryReadRepository,
    val csvImportRepository: CsvImportReadRepository,
    val importEngine: ImportEngine,
    val dbLock: Mutex,
    val strategies: List<CsvImportStrategy>,
)

@Suppress("LongMethod", "ReturnCount")
private suspend fun ScanContext.scanFile(entry: ImportFileEntry): FileOutcome {
    // Don't even download unsupported files.
    val kind = importFileKind(entry.name) ?: return FileOutcome.Skipped
    return try {
        val lastModified = entry.lastModifiedInstant()

        // Incremental skip: a server-provided content hash (e.g. Drive md5Checksum) that matches the
        // last import means the bytes are unchanged, so there is no need to download the file at all.
        // Only remote backends supply this; local entries have a null hash and fall through to
        // download + sha256 below (cheap, no network — and robust against preserved timestamps).
        val remoteContentHash = entry.remoteContentHash
        val tracked =
            dbLock.withLock {
                val tracked = importDirectoryRepository.getTrackedFile(directory.id, entry.ref)
                if (remoteContentHash != null && tracked?.remoteContentHash == remoteContentHash) {
                    return recordUnchanged(entry, lastModified, tracked.checksum, tracked.csvImportId)
                }
                // A file this folder hasn't tracked whose bytes another tracked file already staged: it was moved
                // or copied here, so it points at that import rather than being downloaded and staged again.
                val copy =
                    remoteContentHash
                        ?.takeIf { tracked == null }
                        ?.let { importDirectoryRepository.getStagedFilesByRemoteContentHash(it).firstOrNull() }
                if (copy != null) {
                    return recordUnchanged(entry, lastModified, copy.checksum, copy.csvImportId)
                }
                tracked
            }

        // Always hash the content: a provider that preserves/backdates the timestamp on an edit
        // would otherwise hide a real content change forever. The checksum below decides re-staging.
        val rawBytes = fileSource.download(entry.ref)
        val checksum = importFileChecksum(kind, rawBytes)

        dbLock.withLock {
            // Content unchanged despite a moved timestamp: advance the cursor, don't re-stage.
            if (tracked?.checksum == checksum) {
                return recordUnchanged(entry, lastModified, checksum, tracked.csvImportId)
            }

            val csvImportId =
                importEngine.stageImportFile(kind, entry.name, rawBytes, checksum, lastModified, csvImportRepository, strategies)

            importEngine.recordDirectoryFileImported(
                directoryId = directory.id,
                fileRef = entry.ref,
                fileName = entry.name,
                lastModified = lastModified,
                checksum = checksum,
                remoteContentHash = remoteContentHash,
                csvImportId = csvImportId,
                importedAt = Clock.System.now(),
            )
        }
        FileOutcome.Downloaded
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (expected: Exception) {
        scanLogger.e(expected) { "Scan failed for ${entry.name} in '${directory.name}': ${expected.message}" }
        FileOutcome.Failed("${entry.name}: ${expected.message}")
    }
}

/**
 * Advances [entry]'s cursor over content already staged as [csvImportId]. Once every tracked copy of that import has the
 * entry's name, the import takes it too: the file was renamed at its source, and rules read the new name from now on.
 * Copies under different names leave the import's name alone, so two folders can't rename it back and forth.
 */
private suspend fun ScanContext.recordUnchanged(
    entry: ImportFileEntry,
    lastModified: Instant,
    checksum: String?,
    csvImportId: CsvImportId?,
): FileOutcome {
    importEngine.recordDirectoryFileImported(
        directoryId = directory.id,
        fileRef = entry.ref,
        fileName = entry.name,
        lastModified = lastModified,
        checksum = checksum,
        remoteContentHash = entry.remoteContentHash,
        csvImportId = csvImportId,
        importedAt = Clock.System.now(),
    )
    csvImportId?.let { adoptTrackedName(it) }
    return FileOutcome.Unchanged
}

/** Gives [csvImportId] the name its tracked files share, when they all share one it lacks. */
private suspend fun ScanContext.adoptTrackedName(csvImportId: CsvImportId) {
    val name =
        importDirectoryRepository
            .getTrackedFilesForCsvImport(csvImportId)
            .map { it.fileName }
            .distinct()
            .singleOrNull() ?: return
    val current = csvImportRepository.getImport(csvImportId).first()?.originalFileName ?: return
    if (current != name) importEngine.renameCsvImport(csvImportId, name)
}

/**
 * Forgets the tracked files [listedRefs] lacks, and returns how many it forgot. A file that was the last tracked copy of
 * an import never applied takes the import with it: nothing was booked from it, and the file can be downloaded again.
 */
private suspend fun ScanContext.forgetVanishedFiles(listedRefs: Set<String>): Int =
    dbLock.withLock {
        importDirectoryRepository
            .getTrackedFiles(directory.id)
            .first()
            .filter { it.fileRef !in listedRefs }
            .count { forget(it) }
    }

/** Forgets [file], unless it is the only tracked copy of an applied import; returns whether it was forgotten. */
private suspend fun ScanContext.forget(file: ImportDirectoryFile): Boolean {
    val csvImportId = file.csvImportId
    if (csvImportId == null || importDirectoryRepository.getTrackedFilesForCsvImport(csvImportId).size > 1) {
        importEngine.forgetDirectoryFile(directory.id, file.fileRef)
        csvImportId?.let { adoptTrackedName(it) }
        return true
    }
    val applied = (csvImportRepository.getImport(csvImportId).first()?.applicationCount ?: 0) > 0
    // Deleting the import forgets every file staged into it, this one included.
    if (!applied) importEngine.deleteCsvImport(csvImportId)
    return !applied
}

private fun ImportFileEntry.lastModifiedInstant(): Instant = lastModifiedEpochMs?.let(Instant::fromEpochMilliseconds) ?: Clock.System.now()

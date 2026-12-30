package com.moneymanager.importdirectory

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.csvimporter.FolderScan
import com.moneymanager.csvimporter.FolderScanner
import com.moneymanager.database.sourcePath
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.query.FolderEntry
import com.moneymanager.tasks.Progress
import com.moneymanager.tasks.TaskScope
import kotlin.time.Clock

/**
 * Looks through [folders] and reads what is new. Only this device's own folders on a disk can be looked in. One folder or
 * file that fails never stops the rest. A file that couldn't be read before is only listed, unless [again] has its path
 * or it or the strategies changed.
 */
suspend fun ImportRun.prepareFolders(
    scope: TaskScope,
    scanner: FolderScanner,
    folders: List<FolderEntry>,
    again: Set<String> = emptySet(),
    everything: Boolean = false,
): Adding {
    val strategies = fileStrategies()
    val here =
        database.read.importFoldersQueries
            .localFoldersForDevice(device.installation)
            .awaitAsList()
            .map { it.id }
            .toSet()
    var adding = nothing()
    for ([index, folder] in folders.withIndex()) {
        scope.report("Folder ${index + 1} of ${folders.size}", index.toFloat() / folders.size)
        val local = folder.localPath != null
        if (local && folder.id !in here) {
            adding += Adding(empty(), folders = listOf(PreparedFolder(folder.name, RunStatus.ELSEWHERE)))
            continue
        }
        runCatchingCancellable {
            scope.child("folder:${folder.id}", folder.name, "Looking through it") {
                // Said on the run too, which is what shows it: many files take minutes.
                val progress = { now: Progress ->
                    report(now)
                    val done = index + (now.fraction ?: 0f)
                    scope.report(Progress("${folder.name}: ${now.detail}", done / folders.size))
                }
                val scan =
                    if (local) {
                        scanner.scanLocal(folder.id, strategies, again, everything, progress)
                    } else {
                        scanner.scanDrive(folder.id, strategies, again, everything, progress)
                    }
                adding += scanned(folder, scan)
                "Done"
            }
        }.onFailure { failed ->
            adding +=
                Adding(
                    empty(),
                    folders = listOf(PreparedFolder(folder.name, RunStatus.FAILED)),
                    attention =
                        listOf(Attention(AttentionKind.FAILED, folder.name, failed.message ?: "The folder can't be looked in")),
                )
        }
    }
    return adding
}

/**
 * Downloads the files of [folder] again: every file is fetched, also those that couldn't be read before, and what was
 * read of them before is read again with the strategies as they are now. As with any run, nothing is saved before the
 * report is confirmed, so what would go is said first.
 */
suspend fun ImportRun.prepareFolderAgain(
    scope: TaskScope,
    scanner: FolderScanner,
    folder: FolderEntry,
): Adding {
    val found = prepareFolders(scope, scanner, listOf(folder), everything = true)
    // What a newer file takes the place of is left to the replacement, which a person is asked about.
    val replaced = found.found.replacements().map { it.previous }
    val read = sourcesInUse(folder.id) - found.sources() - replaced.toSet()
    if (read.isEmpty()) return found
    return found + prepareReadAgain(scope, sources = read)
}

private suspend fun ImportRun.sourcesInUse(folder: Long): Set<SourceKey> =
    database.read.importFoldersQueries
        .filesInFolder(folder)
        .awaitAsList()
        .mapNotNull {
            database.read.importFoldersQueries
                .folderFileSource(it.id)
                .awaitAsOneOrNull()
        }.filterNot {
            database.read.sourceLifecycleQueries
                .isSourceRemoved(it)
                .awaitAsOne()
        }.map {
            SourceKey(
                database.read.filesQueries
                    .sourceChecksum(it)
                    .awaitAsOne(),
            )
        }.toSet()

private fun scanned(
    entry: FolderEntry,
    scan: FolderScan,
): Adding {
    val folder = entry.name
    val root = entry.localPath ?: folder
    val origins = scan.places.associate { [source, path] -> source to Origin(folder, sourcePath(root, path)) }
    val [asked, failed] = scan.problems.partition { it.waiting != null }
    return Adding(
        scan,
        origins,
        questions =
            asked.map { problem ->
                val waiting = checkNotNull(problem.waiting)
                Question(folder, problem.path, waiting.file, waiting.reading, waiting = waiting)
            },
        folders = listOf(PreparedFolder(folder)),
        unasked = if (entry.unasked) scan.found else emptySet(),
        attention = failed.map { Attention(AttentionKind.FILE, sourcePath(root, it.path), it.reason) },
    )
}

private fun ImportRun.empty(): FolderScan = FolderScan.of(database, ChangeStamp(Clock.System.now(), device))

fun ImportRun.nothing(): Adding = Adding(empty())

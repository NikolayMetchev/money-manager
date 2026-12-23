package com.moneymanager.core.imports

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.core.model.ChangeStamp
import com.moneymanager.core.queries.FolderEntry
import com.moneymanager.core.strategy.FolderScan
import com.moneymanager.core.strategy.FolderScanner
import com.moneymanager.coroutines.runCatchingCancellable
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
): Adding {
    val strategies = fileStrategies()
    val here =
        database.importFoldersQueries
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
                val scan =
                    if (local) {
                        scanner.scanLocal(folder.id, strategies, again)
                    } else {
                        scanner.scanDrive(folder.id, strategies, again)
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

private fun scanned(
    entry: FolderEntry,
    scan: FolderScan,
): Adding {
    val folder = entry.name
    val origins = scan.places.associate { [source, path] -> source to Origin(folder, path) }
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
        attention = failed.map { Attention(AttentionKind.FILE, "$folder/${it.path}", it.reason) },
    )
}

private fun ImportRun.empty(): FolderScan = FolderScan.of(database, ChangeStamp(Clock.System.now(), device))

internal fun ImportRun.nothing(): Adding = Adding(empty())

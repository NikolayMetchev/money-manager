package com.moneymanager.core.imports

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.core.engine.ImportReport
import com.moneymanager.core.engine.RequestStatus
import com.moneymanager.core.model.SourceKey
import com.moneymanager.core.queries.FolderEntry
import com.moneymanager.core.strategy.FolderScan
import com.moneymanager.core.strategy.FolderScanner
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.tasks.TaskScope

/**
 * Looks through [folders] and adds what is new. [device] is this device in the database, if it has one: only its own
 * folders on a disk can be looked in. One folder or file that fails never stops the rest.
 */
suspend fun ImportRun.addFolders(
    scope: TaskScope,
    scanner: FolderScanner,
    folders: List<FolderEntry>,
    device: Long?,
    replaced: Replaced,
) {
    val strategies = fileStrategies()
    val here =
        device
            ?.let { database.importFoldersQueries.localFoldersForDevice(it).awaitAsList() }
            .orEmpty()
            .map { it.id }
            .toSet()
    for ([index, folder] in folders.withIndex()) {
        scope.report("Folder ${index + 1} of ${folders.size}", index.toFloat() / folders.size)
        val local = folder.localPath != null
        if (local && folder.id !in here) {
            this.folders += FolderOutcome(folder.name, RunStatus.ELSEWHERE)
            continue
        }
        runCatchingCancellable {
            scope.child("folder:${folder.id}", folder.name, "Looking through it") {
                val scan =
                    if (local) {
                        scanner.scanLocal(folder.id, checkNotNull(device), strategies)
                    } else {
                        scanner.scanDrive(folder.id, strategies, device)
                    }
                save(folder.name, scan, replaced)
                "Done"
            }
            val changed = files.any { it.folder == folder.name && it.status != RunStatus.UNCHANGED && it.status != RunStatus.HELD }
            this.folders += FolderOutcome(folder.name, if (changed) RunStatus.CHANGED else RunStatus.UNCHANGED)
        }.onFailure { failed ->
            this.folders += FolderOutcome(folder.name, RunStatus.FAILED)
            needs(AttentionKind.FAILED, folder.name, failed.message ?: "The folder can't be looked in")
        }
    }
}

private suspend fun ImportRun.save(
    folder: String,
    scan: FolderScan,
    replaced: Replaced,
) {
    scan.problems.forEach { needs(AttentionKind.FILE, "$folder/${it.path}", it.reason) }
    if (scan.found.isEmpty()) return
    var chosen = scan
    var preview = scan.preview()
    if (preview.report.status == RequestStatus.READY && preview.report.transactionsRemoved.isNotEmpty()) {
        val leaving =
            preview.report.sources
                .filter { it.gone > 0 && it.source !in scan.found }
                .associate { it.source to it.name }
        when (replaced) {
            Replaced.REMOVE_OLD -> {}

            Replaced.KEEP_BOTH -> {
                preview = scan.preview(leaving.keys)
            }

            Replaced.ASK -> {
                hold(folder, leaving)
                chosen = scan.without(leaving.keys)
                preview = chosen.preview()
            }
        }
    }
    val report = preview.confirm()
    if (report.status == RequestStatus.SAVED) {
        record(folder, report)
        return
    }
    // One file that is refused would hold back all of them, so each is tried by itself.
    for (one in chosen.fileByFile()) {
        val alone = one.preview().confirm()
        if (alone.status == RequestStatus.SAVED) {
            record(folder, alone)
        } else {
            val name = alone.sources.firstOrNull()?.name ?: folder
            files += FileOutcome(folder, name, RunStatus.FAILED)
            needs(AttentionKind.FAILED, "$folder: $name", problemsOf(alone) ?: "It was refused")
        }
    }
}

private fun ImportRun.hold(
    folder: String,
    leaving: Map<SourceKey, String>,
) {
    for (name in leaving.values) {
        files += FileOutcome(folder, name, RunStatus.HELD)
        needs(
            AttentionKind.REPLACES,
            "$folder: $name",
            "A newer file takes its place, and transactions would disappear. Say whether to keep it or remove it.",
        )
    }
}

private fun ImportRun.record(
    folder: String,
    report: ImportReport,
) {
    saved(report)
    report.sources.forEach { fileRead(folder, it) }
}

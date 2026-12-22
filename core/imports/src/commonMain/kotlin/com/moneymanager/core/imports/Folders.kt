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

private val SAVED_STATUSES = setOf(RunStatus.ADDED, RunStatus.CHANGED, RunStatus.REMOVED)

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
            val changed = files.any { it.folder == folder.name && it.status in SAVED_STATUSES }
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
    val present = scan.found
    val whole = attempt(folder, scan, replaced, present)
    if (whole.report.status == RequestStatus.SAVED) {
        record(folder, whole.report)
        return
    }
    // One file that is refused would hold back all of them, so each is tried by itself.
    for (one in whole.scan.fileByFile()) {
        val alone = attempt(folder, one, replaced, present)
        if (alone.report.status == RequestStatus.SAVED) {
            record(folder, alone.report)
        } else {
            val name = one.paths.joinToString()
            files += FileOutcome(folder, name, RunStatus.FAILED)
            needs(AttentionKind.FAILED, "$folder: $name", problemsOf(alone.report) ?: "It was refused")
        }
    }
}

/** What saving [scan] came to, and the part of it that was to be saved. */
private class Attempt(
    val report: ImportReport,
    val scan: FolderScan,
)

/**
 * The one way a scan is saved, whole or a file at a time: nothing is confirmed before what would disappear with a
 * replaced file has been kept, held back or given up as [replaced] says. What is [present] in the folder never goes, even
 * when [scan] is one file of it: two files may have swapped names.
 */
private suspend fun ImportRun.attempt(
    folder: String,
    scan: FolderScan,
    replaced: Replaced,
    present: Set<SourceKey>,
): Attempt {
    var chosen = scan
    return runCatchingCancellable {
        var preview = scan.preview(present)
        if (preview.report.status == RequestStatus.READY && preview.report.transactionsRemoved.isNotEmpty()) {
            val leaving =
                preview.report.sources
                    .filter { it.gone > 0 && it.source !in present }
                    .associate { it.source to it.name }
            when (replaced) {
                Replaced.REMOVE_OLD -> {
                    val unreadable = spoiled(scan, leaving.keys)
                    if (unreadable.isNotEmpty()) {
                        holdUnreadable(folder, leaving, unreadable)
                        chosen = scan.without(unreadable.keys)
                        preview = chosen.preview(present)
                    }
                }

                Replaced.KEEP_BOTH -> {
                    preview = scan.preview(present + leaving.keys)
                }

                Replaced.ASK -> {
                    hold(folder, leaving)
                    chosen = scan.without(leaving.keys)
                    preview = chosen.preview(present)
                }
            }
        }
        Attempt(preview.confirm(), chosen)
    }.getOrElse {
        // A preview throws for what a request is refused for, where saving it would report it.
        if (it !is IllegalArgumentException) throw it
        Attempt(ImportReport(RequestStatus.REFUSED, problems = listOf(it.message ?: "The request is not valid")), chosen)
    }
}

/** Those of [leaving] whose new version has rows that can't be read, and why. */
private suspend fun ImportRun.spoiled(
    scan: FolderScan,
    leaving: Set<SourceKey>,
): Map<SourceKey, String> =
    scan
        .replacements()
        .filter { it.previous in leaving }
        .mapNotNull { old ->
            database.newlyUnread(old)?.let { old.previous to it }
        }.toMap()

private fun ImportRun.holdUnreadable(
    folder: String,
    names: Map<SourceKey, String>,
    reasons: Map<SourceKey, String>,
) {
    for ([source, reason] in reasons) {
        val name = names.getValue(source)
        files += FileOutcome(folder, name, RunStatus.HELD)
        needs(AttentionKind.UNREAD, "$folder: $name", "$reason. The old one was kept.")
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

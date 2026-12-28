package com.moneymanager.importdirectory

import com.moneymanager.csvimporter.FolderScan
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.importengineapi.ImportReport
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.tasks.within

/**
 * Adds what [adding] has from folders and connections that are added without asking, and returns the rest, which is shown
 * before it is added: what was asked for, the questions, and what would do more than add. Preview and confirm what is
 * returned, also when there is nothing to save in it.
 */
suspend fun ImportRun.addUnasked(
    adding: Adding,
    added: suspend (Previewed, ImportReport) -> Unit = { _, _ -> },
): Adding {
    val wanted = adding.sources() intersect adding.unasked
    if (wanted.isEmpty()) return adding
    val accepted =
        mostThatNeedntWait(Adding(adding.found, adding.origins, downloads = adding.downloads), wanted, Replaced.ASK) {
            it.doesNoMoreThanAdd()
        } ?: return adding
    // A refused save, as after another write, leaves everything to be shown.
    val report = confirm(accepted)
    if (report != null && report.status != RequestStatus.SAVED) return adding
    report?.let { added(accepted, it) }
    var rest = adding.found
    accepted.adding.sources().forEach { rest = rest.leaving(it) }
    return adding.with(found = rest)
}

/**
 * What a front end saves that can't show a report first, such as the command line: all of [preview], but for what would do
 * something that nobody asked for. That is left out and noted as waiting, so it is shown before it is added. Asked for is
 * that a file takes the place of the one that [replaced] says to remove, and, with [removalsAsked], that payments go which
 * the strategies no longer give.
 */
suspend fun ImportRun.previewToSaveAtOnce(
    adding: Adding,
    replaced: Replaced,
    removalsAsked: Boolean = false,
): Previewed {
    val previewed = preview(adding, replaced)

    suspend fun Previewed.needsNoYes(): Boolean {
        val report = report ?: return true
        if (report.status != RequestStatus.READY) return true
        if (report.decisionsForReview.isNotEmpty()) return false
        return removalsAsked || report.transactionsRemoved.isEmpty() || report.onlyReplaces(adding, replaced)
    }
    if (previewed.needsNoYes()) return previewed

    // What is held back or refused is already said, and the rest is tried again without it.
    val left = previewed.adding
    val accepted =
        mostThatNeedntWait(left, left.sources(), replaced) { it.needsNoYes() && it.held.isEmpty() && it.refused.isEmpty() }
    val taken = accepted?.adding?.sources().orEmpty()
    val kept = accepted ?: preview(left.with(found = left.found.only(emptySet())), replaced)
    return Previewed(
        kept.attempt,
        left.with(found = kept.adding.found).waitingFor(left.sources() - taken),
        previewed.held,
        previewed.refused,
    )
}

/** The most of [wanted] that [quiet] accepts, tried as a whole and then in ever smaller parts. Null if nothing is. */
private suspend fun ImportRun.mostThatNeedntWait(
    adding: Adding,
    wanted: Set<SourceKey>,
    replaced: Replaced,
    quiet: suspend (Previewed) -> Boolean,
): Previewed? {
    suspend fun quietly(scan: FolderScan): Previewed? =
        preview(Adding(scan, adding.origins, downloads = adding.downloads), replaced).takeIf { quiet(it) }
    var accepted: Previewed? = null
    var tries = 0
    mostAccepted(adding.found.only(emptySet()), adding.found.only(wanted).itemByItem(), FolderScan::plus) { all, _ ->
        val previewed = within("Seeing what can be added without asking, try ${++tries}") { quietly(all) }
        if (previewed != null) accepted = previewed
        previewed != null
    }
    return accepted
}

/** Whether nothing disappears, no decision loses its record, and no file that could be read before now can't. */
private suspend fun Previewed.doesNoMoreThanAdd(): Boolean {
    val report = report ?: return false
    if (held.isNotEmpty() || refused.isNotEmpty() || report.status != RequestStatus.READY) return false
    if (report.transactionsRemoved.isNotEmpty() || report.decisionsForReview.isNotEmpty()) return false
    val replaced = adding.found.replacements()
    val gone = report.sourcesThatLose()
    return replaced.none { it.previous in gone }
}

private fun ImportReport.sourcesThatLose(): Set<SourceKey> =
    sources
        .filter { it.gone > 0 }
        .map { it.source }
        .toSet()

/** Whether what goes, goes only with files that a person said a newer one takes the place of. */
private suspend fun ImportReport.onlyReplaces(
    adding: Adding,
    replaced: Replaced,
): Boolean {
    if (replaced != Replaced.REMOVE_OLD) return false
    val gone = sourcesThatLose()
    val previous = adding.found.replacements().map { it.previous }
    return gone.isNotEmpty() && previous.containsAll(gone)
}

private const val WAITS = "It would do more than add, so it waits. Add it in the app, which shows first what it does."

/** With what is said about [sources], which this run leaves for a person to look at. */
private fun Adding.waitingFor(sources: Set<SourceKey>): Adding {
    val [downloaded, read] = sources.partition { source -> downloads.any { it.source == source } }
    val connections = downloads.filter { it.source in downloaded }
    return noting(
        files = read.map { originOf(it) }.map { FileOutcome(it.folder, it.name, RunStatus.HELD) },
        downloadOutcomes = connections.map { DownloadOutcome(it.connection, it.strategy, RunStatus.HELD) },
        attention =
            read.map { originOf(it) }.map { origin ->
                val subject = origin.folder?.let { "$it: ${origin.name}" } ?: origin.name
                Attention(AttentionKind.WAITS, subject, WAITS)
            } +
                connections.map { Attention(AttentionKind.WAITS, it.connection, WAITS) } +
                connections.flatMap { connection ->
                    connection.errors.map { Attention(AttentionKind.CONNECTION, connection.connection, it) }
                },
    )
}

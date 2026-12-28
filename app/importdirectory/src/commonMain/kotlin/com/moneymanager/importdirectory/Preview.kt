package com.moneymanager.importdirectory

import co.touchlab.kermit.Logger
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.csvimporter.FolderScan
import com.moneymanager.database.Ledger
import com.moneymanager.database.LedgerCopy
import com.moneymanager.database.onCopy
import com.moneymanager.database.write
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.importengineapi.ImportReport
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importengineapi.staleReport
import com.moneymanager.importer.ImportPreview
import com.moneymanager.tasks.step
import com.moneymanager.tasks.within

/** What [Adding] would do. Confirm it to save it, or drop it and nothing has changed. */
class Previewed internal constructor(
    /** Null when there is nothing to save. */
    internal val attempt: Attempt?,
    /** What is left of [Adding] once what is held back or refused is out. */
    val adding: Adding,
    internal val held: List<Pair<FileOutcome, Attention>>,
    internal val refused: List<Refusal>,
) {
    /** What confirming will do, or null when there is nothing to save. */
    val report: ImportReport? get() = attempt?.report

    internal suspend fun save(): ImportReport? = attempt?.save?.invoke()

    /** What the request can't take, by its name, and why. It is left out of the report. */
    val refusals: List<Pair<String, String>> get() = refused.map { it.origin.name to it.reason }

    /** Everything that a person is told besides the report, by what it is about: what was left out or held back, and why. */
    val notes: List<Pair<String, String>>
        get() = adding.attention.map { it.subject to it.reason } + held.map { it.second.subject to it.second.reason } + refusals
}

/** One try at saving: what it would do, and doing it. */
internal class Attempt(
    val report: ImportReport,
    val save: suspend () -> ImportReport,
)

private val logger = Logger.withTag("Preview")

private typealias Try = suspend (FolderScan, Set<SourceKey>) -> Attempt

internal class Refusal(
    val source: SourceKey,
    val origin: Origin,
    val reason: String,
    val isDownload: Boolean,
)

/**
 * Works out what saving [adding] does, without saving. Something that is refused is found and left out, so that it doesn't
 * hold back the rest. [replaced] says what to do where a newer file takes the place of one and payments would disappear.
 * It is worked out on a copy of the database, so that the database can be read meanwhile and shows what is saved.
 */
suspend fun ImportRun.preview(
    adding: Adding,
    replaced: Replaced,
): Previewed {
    if (adding.isEmpty) return Previewed(null, adding, emptyList(), emptyList())
    return step("Working out the report: ${adding.found.files.size} file(s), ${adding.found.downloads.size} download(s)") {
        val ledger = ledger
        if (ledger == null) {
            preview(adding, replaced) { scan, keep -> inPlace(scan, keep) }
        } else {
            ledger.onCopy { copy -> preview(adding, replaced) { scan, keep -> ledger.onCopied(copy, scan, keep) } }
        }
    }
}

private suspend fun ImportRun.preview(
    adding: Adding,
    replaced: Replaced,
    tryPreview: Try,
): Previewed {
    // What is in a folder never goes for a file of it being left out: two files may have swapped names.
    val present = adding.sources()
    val refused = mutableListOf<Refusal>()
    var chosen = adding.found
    var preview = tryPreview(chosen, present)
    if (preview.report.status == RequestStatus.REFUSED) {
        logger.i { "The preview was refused, so finding out what by: ${problemsOf(preview.report)}" }
        chosen = withoutRefused(adding, present, refused, tryPreview)
        preview = tryPreview(chosen, present)
    }
    val held = mutableListOf<Pair<FileOutcome, Attention>>()
    if (preview.report.status == RequestStatus.READY && preview.report.transactionsRemoved.isNotEmpty()) {
        val leaving =
            preview.report.sources
                .filter { it.gone > 0 && it.source !in present }
                .associate { it.source to it.name }
        when (replaced) {
            Replaced.REMOVE_OLD -> {
                val unreadable = spoiled(chosen, leaving.keys)
                if (unreadable.isNotEmpty()) {
                    val folders = foldersOfReplaced(adding, chosen)
                    for ([source, reason] in unreadable) {
                        val name = leaving.getValue(source)
                        held +=
                            FileOutcome(folders[source], name, RunStatus.HELD) to
                            Attention(AttentionKind.UNREAD, "${folders[source]}: $name", "$reason. The old one was kept.")
                    }
                    chosen = chosen.without(unreadable.keys)
                    preview = within("Again without what has unreadable rows") { tryPreview(chosen, present) }
                }
            }

            Replaced.KEEP_BOTH -> {
                preview = within("Again keeping the replaced files") { tryPreview(chosen, present + leaving.keys) }
            }

            Replaced.ASK -> {
                val folders = foldersOfReplaced(adding, chosen)
                for ([source, name] in leaving) {
                    held +=
                        FileOutcome(folders[source], name, RunStatus.HELD) to
                        Attention(
                            AttentionKind.REPLACES,
                            "${folders[source]}: $name",
                            "A newer file takes its place, and transactions would disappear. Say whether to keep it or remove it.",
                        )
                }
                chosen = chosen.without(leaving.keys)
                preview = within("Again without what replaces files") { tryPreview(chosen, present) }
            }
        }
    }
    return Previewed(preview, adding.with(found = chosen), held, refused)
}

/** Saves what was previewed, as one change, without working it out again, and notes what came of the run. */
suspend fun ImportRun.confirm(previewed: Previewed): ImportReport? {
    val adding = previewed.adding
    val report = previewed.save()
    adding.attention.forEach { needs(it.kind, it.subject, it.reason) }
    adding.questions.forEach { question ->
        needs(AttentionKind.FILE, question.folder?.let { "$it/${question.path}" } ?: question.path, question.reason())
    }
    files += adding.files
    downloads += adding.downloadOutcomes
    previewed.held.forEach { [file, attention] ->
        files += file
        needs(attention.kind, attention.subject, attention.reason)
    }
    previewed.refused.forEach { refused(it.origin, it.reason, it.isDownload) }
    val sources = adding.sources()
    if (report != null && report.status != RequestStatus.SAVED) {
        val reason = problemsOf(report) ?: "It was refused"
        sources.forEach { source ->
            refused(adding.originOf(source), reason, adding.downloads.any { it.source == source })
        }
    }
    val saved = report?.takeIf { it.status == RequestStatus.SAVED }
    saved?.let { noteSaved(it, adding, previewed) }
    for (folder in adding.folders) {
        val changed = files.any { it.folder == folder.name && it.status in SAVED_STATUSES }
        folders += FolderOutcome(folder.name, folder.status ?: if (changed) RunStatus.CHANGED else RunStatus.UNCHANGED)
    }
    return report
}

private suspend fun ImportRun.noteSaved(
    report: ImportReport,
    adding: Adding,
    previewed: Previewed,
) {
    saved(report)
    val downloaded = adding.downloads.map { it.source }.toSet()
    val refused = previewed.refused.map { it.source }.toSet()
    val replacedIn = foldersOfReplaced(adding, adding.found)
    report.sources.filterNot { it.source in downloaded || it.source in refused }.forEach {
        fileRead(adding.origins[it.source]?.folder ?: replacedIn[it.source], it)
    }
    for (download in adding.downloads.filter { it.source in adding.sources() }) {
        val source = report.sources.firstOrNull { it.source == download.source }
        val status =
            when {
                download.errors.isNotEmpty() -> RunStatus.FAILED
                download.again && source != null -> source.status()
                else -> RunStatus.ADDED
            }
        downloads += DownloadOutcome(download.connection, download.strategy, status, source?.new ?: 0)
        if ((source?.unreadRows ?: 0) > 0) {
            needs(AttentionKind.UNREAD, download.connection, "${source?.unreadRows} item(s) couldn't be read")
        }
        download.errors.forEach { needs(AttentionKind.CONNECTION, download.connection, it) }
    }
}

private fun ImportRun.refused(
    origin: Origin,
    reason: String,
    isDownload: Boolean,
) {
    if (isDownload) {
        downloads += DownloadOutcome(origin.name, origin.folder.orEmpty(), RunStatus.FAILED)
        needs(AttentionKind.FAILED, origin.name, reason)
    } else {
        files += FileOutcome(origin.folder, origin.name, RunStatus.FAILED)
        needs(AttentionKind.FAILED, origin.folder?.let { "$it: ${origin.name}" } ?: origin.name, reason)
    }
}

/**
 * Finds what is refused and takes it out. The result is what adding one item at a time, as long as it is taken, would
 * give.
 */
private suspend fun ImportRun.withoutRefused(
    adding: Adding,
    present: Set<SourceKey>,
    refused: MutableList<Refusal>,
    tryPreview: Try,
): FolderScan {
    val items = adding.found.itemByItem()
    var tries = 0
    return mostAccepted(FolderScan.of(database, adding.found.time), items, FolderScan::plus) { all, added ->
        val report = within("Something was refused, finding it, try ${++tries}") { tryPreview(all, present) }.report
        val taken = report.status != RequestStatus.REFUSED
        val only = added.singleOrNull()
        if (!taken && only != null) {
            val source = only.sourcesFound().first()
            val reason = problemsOf(report) ?: "It was refused"
            logger.i { "Left out ${adding.originOf(source).name}: $reason" }
            refused += Refusal(source, adding.originOf(source), reason, only.downloads.isNotEmpty())
        }
        taken
    }
}

/**
 * The most of [items] that [accepts] takes together with [start], kept in their order. A group that is refused is halved
 * until what is wrong with it is found, so a few bad items among many cost a few tries each, not one try for every item.
 * [accepts] is given everything that would then be taken and the items that are new in it.
 */
internal suspend fun <T> mostAccepted(
    start: T,
    items: List<T>,
    plus: (T, T) -> T,
    accepts: suspend (all: T, added: List<T>) -> Boolean,
): T {
    var accepted = start

    suspend fun add(group: List<T>) {
        val all = group.fold(accepted, plus)
        if (accepts(all, group)) {
            accepted = all
        } else if (group.size > 1) {
            add(group.subList(0, group.size / 2))
            add(group.subList(group.size / 2, group.size))
        }
    }
    if (items.isNotEmpty()) add(items)
    return accepted
}

private suspend fun inPlace(
    scan: FolderScan,
    keep: Set<SourceKey>,
): Attempt {
    val preview = refusing { scan.preview(keep) }
    return Attempt(preview.report) { preview.confirm() }
}

private suspend fun Ledger.onCopied(
    copy: LedgerCopy,
    scan: FolderScan,
    keep: Set<SourceKey>,
): Attempt {
    val recorded = copy.recording { database -> refusing { scan.preview(keep, database) } }
    val report = recorded.result.report
    return Attempt(report) {
        when {
            report.status != RequestStatus.READY -> report
            write(recorded.writes) -> report.copy(status = RequestStatus.SAVED)
            else -> staleReport()
        }
    }
}

// A preview throws for what a request is refused for, where saving it would report it.
private suspend fun refusing(preview: suspend () -> ImportPreview): ImportPreview =
    runCatchingCancellable { preview() }.getOrElse {
        if (it !is IllegalArgumentException) throw it
        ImportPreview.refused(it)
    }

private fun FolderScan.sourcesFound(): Set<SourceKey> = found + downloads.map { it.batch.source }

internal fun Adding.sources(): Set<SourceKey> = found.sourcesFound()

internal fun Adding.originOf(source: SourceKey): Origin = origins[source] ?: Origin(null, source.value)

/** The folder of each file that another takes the place of. */
private suspend fun foldersOfReplaced(
    adding: Adding,
    scan: FolderScan,
): Map<SourceKey, String?> = scan.replacements().associate { it.previous to adding.origins[it.source]?.folder }

/** Those of [leaving] whose new version has rows that can't be read, and why. */
private suspend fun ImportRun.spoiled(
    scan: FolderScan,
    leaving: Set<SourceKey>,
): Map<SourceKey, String> =
    scan
        .replacements()
        .filter { it.previous in leaving }
        .mapNotNull { old -> database.newlyUnread(old)?.let { old.previous to it } }
        .toMap()

private val SAVED_STATUSES = setOf(RunStatus.ADDED, RunStatus.CHANGED, RunStatus.REMOVED)

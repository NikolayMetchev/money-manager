package com.moneymanager.importdirectory

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.apiimporter.connections
import com.moneymanager.apiimporter.readStoredDownload
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.csvimporter.FileReading
import com.moneymanager.csvimporter.FolderScan
import com.moneymanager.csvimporter.OpenedFile
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.csvimporter.askingForAccount
import com.moneymanager.csvimporter.readFile
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.domain.model.ACCOUNT_NOT_CHOSEN
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.pdf.PdfReadStep
import com.moneymanager.query.FolderEntry
import com.moneymanager.query.PdfQueries
import com.moneymanager.tasks.TaskScope
import kotlin.time.Clock
import kotlin.time.Instant

private data class StoredFile(
    val source: Long,
    val name: String,
    val checksum: String,
    val producedAt: Instant,
)

/**
 * Reads the stored files and downloads again with the strategies as they are now, each with the strategy and the account
 * it had, and saves none of it. Only what changed will be written. [folders] limits it to the files found in them,
 * [sources] to those sources and [strategy] to what that strategy read; each is all when null.
 *
 * What was kept and never added is only read when [sources] names it: a file that no strategy read, or a download whose
 * report wasn't confirmed.
 *
 * A person can say how the files are read: [readAs] is the strategy to read them with, and [typed] the pages of a PDF as
 * typed, counted from 0, instead of what was typed before. Then nothing is held back for losing what was read before,
 * as the person asked for it, and the report says what goes.
 */
suspend fun ImportRun.prepareReadAgain(
    scope: TaskScope,
    folders: List<FolderEntry>? = null,
    sources: Set<SourceKey>? = null,
    strategy: String? = null,
    clock: () -> Instant = { Clock.System.now() },
    readAs: String? = null,
    typed: Map<Int, List<String>>? = null,
): Adding {
    val wanted = folders?.flatMap { sourcesIn(it.id) }?.toSet()
    val used =
        database.read.ledgerQueries
            .sourceStrategies()
            .awaitAsList()
            .associate { it.checksum to it.strategy }
    val stored =
        database.read.filesQueries
            .filesToReadAgain(with_kept = if (sources == null) 0L else 1L)
            .awaitAsList()
            .map { StoredFile(it.source_id, it.name, it.checksum, Instant.parse(it.produced_at)) }
            .filter { wanted == null || it.source in wanted }
            .filter { sources == null || SourceKey(it.checksum) in sources }
            .filter { strategy == null || used[it.checksum].equals(strategy, ignoreCase = true) }
    val strategies = fileStrategies()
    val read = mutableListOf<FileBatch>()
    val left = mutableListOf<Adding>()
    for ([index, file] in stored.withIndex()) {
        val counted = "File ${index + 1} of ${stored.size}"
        scope.report(counted, index.toFloat() / stored.size)
        val onStep = scope.reportingSteps(counted, file.name, index, stored.size)
        runCatchingCancellable {
            when (val reading = reread(file, used[file.checksum], strategies, readAs, typed, onStep)) {
                is Reread.Read -> read += reading.file
                is Reread.Left -> left += reading.why
            }
        }.onFailure { failed ->
            left += leftAs(file, RunStatus.FAILED, AttentionKind.FILE, failed.message ?: "It can't be read")
        }
    }
    val adding =
        Adding(
            FolderScan.of(database, ChangeStamp(clock(), device), files = read),
            read.associate { it.batch.source to Origin(null, it.fileName) },
        )
    val downloads = if (folders == null) downloadsAgain(scope, sources, strategy, clock) else nothing()
    return left.fold(adding) { all, one -> all + one } + downloads
}

/** What reading one stored file again came to. */
private sealed interface Reread {
    class Read(
        val file: FileBatch,
    ) : Reread

    class Left(
        val why: Adding,
    ) : Reread
}

private fun ImportRun.leftAs(
    file: StoredFile,
    status: RunStatus,
    kind: AttentionKind?,
    reason: String,
    unread: Int = 0,
) = Adding(
    nothing().found,
    files = listOf(FileOutcome(null, file.name, status, unread = unread)),
    attention = listOfNotNull(kind?.let { Attention(it, file.name, reason) }),
)

private suspend fun ImportRun.reread(
    file: StoredFile,
    stored: String?,
    strategies: List<Strategy>,
    readAs: String?,
    typed: Map<Int, List<String>>?,
    onStep: suspend (PdfReadStep) -> Unit,
): Reread {
    val strategyName = readAs ?: stored
    // A person may have chosen it among several, so its own strategy isn't asked whether it still fits best.
    val own = strategyName?.let { strategies.chosen(it) }.orEmpty()
    if (strategyName != null && own.isEmpty()) return Reread.Left(leftAs(file, RunStatus.NO_STRATEGY, null, ""))
    val candidates = own.ifEmpty { strategies }
    val account =
        database
            .chosenOrOwnAccount(file.source)
            ?.let {
                AccountRecord(
                    listOf(
                        Fact(
                            database.read.entitiesQueries
                                .entityName(it)
                                .awaitAsOne(),
                        ),
                    ),
                    emptyList(),
                )
            }
    val bytes =
        database.read.filesQueries
            .originalFile(file.source)
            .awaitAsOne()
    val source = SourceFile(file.name, bytes, account, typed ?: database.typedPages(file.source))
    var reading = readFile(source, file.producedAt, candidates, onStep = onStep)
    // One that was never read, or that a person says how to read, is asked about, as when it arrived.
    if (stored == null || readAs != null) {
        reading = reading.askingForAccount(account)
        if (reading !is FileReading.Read) {
            val said =
                reading.takeUnless { readAs != null && it == FileReading.NotRecognised }
                    ?: FileReading.CannotRead("$readAs can't read it: it hasn't its columns")
            val question = Question(null, file.name, source, said, readAs = readAs)
            return Reread.Left(Adding(nothing().found, questions = listOf(question)))
        }
    }
    val reason =
        when (val read = reading) {
            is FileReading.Read -> return if (readAs == null && typed == null) keptBack(file, read.file) else Reread.Read(read.file)
            is FileReading.CannotRead -> read.reason
            FileReading.NotRecognised -> "No strategy fits it any more"
            is FileReading.Several -> "Several strategies fit: ${read.strategies.joinToString()}"
        }
    return Reread.Left(leftAs(file, RunStatus.FAILED, AttentionKind.FILE, reason))
}

/** Holds back a reading that would lose what was read before, and says so. */
private suspend fun ImportRun.keptBack(
    file: StoredFile,
    read: FileBatch,
): Reread {
    val lost = database.lostRows(file.source, read) ?: return Reread.Read(read)
    val unknown =
        if (read.batch.unread.any { it.reason == ACCOUNT_NOT_CHOSEN }) {
            " The account that was chosen for it isn't recorded."
        } else {
            ""
        }
    val reason = "$lost. Nothing of it was changed.$unknown"
    return Reread.Left(leftAs(file, RunStatus.HELD, AttentionKind.UNREAD, reason, read.batch.unread.size))
}

/** What a person typed of the pages of a PDF, as its latest reading has them. */
suspend fun LedgerDatabase.typedPages(source: Long): Map<Int, List<String>> {
    val latest =
        read.filesQueries
            .readings(source)
            .awaitAsList()
            .lastOrNull() ?: return emptyMap()
    val typed =
        read.filesQueries
            .pdfPages(latest)
            .awaitAsList()
            .filter { it.method == "TYPED" }
            .map { it.page }
    val lines =
        read.filesQueries
            .pdfLines(latest)
            .awaitAsList()
            .groupBy({ it.page }, { it.text })
    // A typed page with no lines is one that was blanked, and it stays so.
    return typed.associate { it.toInt() to lines[it].orEmpty() }
}

/**
 * The text of the PDF [source] line by line, a page at a time: as it was last read, or read now where nothing has. A page
 * that nothing can read is empty, and so is a file that can't be opened.
 */
suspend fun LedgerDatabase.pdfText(
    source: Long,
    name: String,
    bytes: ByteArray,
): List<List<String>> {
    val pdfs = PdfQueries(this)
    val count = pdfs.pageCount(source)
    if (count > 0) {
        return (0 until count).map { index ->
            pdfs
                .page(source, index)
                ?.lines
                ?.map { it.text }
                .orEmpty()
        }
    }
    return runCatchingCancellable { OpenedFile(SourceFile(name, bytes)).pages().map { page -> page.lines.map { it.text } } }
        .getOrDefault(emptyList())
}

private suspend fun ImportRun.sourcesIn(folder: Long): List<Long> =
    database.read.importFoldersQueries
        .filesInFolder(folder)
        .awaitAsList()
        .mapNotNull {
            database.read.importFoldersQueries
                .folderFileSource(it.id)
                .awaitAsOneOrNull()
        }

private suspend fun ImportRun.downloadsAgain(
    scope: TaskScope,
    sources: Set<SourceKey>?,
    strategy: String?,
    clock: () -> Instant,
): Adding {
    val stored =
        database.read.downloadsQueries
            .downloadsToReadAgain()
            .awaitAsList()
            .filter { if (sources == null) it.was_read else SourceKey(it.download_key) in sources }
            .filter { strategy == null || it.strategy_name.equals(strategy, ignoreCase = true) }
    if (stored.isEmpty()) return nothing()
    var adding = nothing()
    for ([index, download] in stored.withIndex()) {
        scope.report("Download ${index + 1} of ${stored.size}", index.toFloat() / stored.size)
        val name = download.connection_name
        runCatchingCancellable {
            val connection = database.connections(removed = true, id = download.connection_id).single()
            val key = SourceKey(download.download_key)
            val batch = database.readStoredDownload(connection, download.source_id, key.value, Instant.parse(download.produced_at))
            val lost = database.lostItems(download.source_id, batch)
            adding +=
                if (lost == null) {
                    Adding(
                        FolderScan.of(database, ChangeStamp(clock(), device), downloads = listOf(batch)),
                        mapOf(key to Origin(download.strategy_name, name)),
                        downloads = listOf(PreparedConnection(name, download.strategy_name, key, emptyList(), download.was_read)),
                    )
                } else {
                    Adding(
                        nothing().found,
                        downloadOutcomes = listOf(DownloadOutcome(name, download.strategy_name, RunStatus.HELD)),
                        attention = listOf(Attention(AttentionKind.UNREAD, name, "$lost. Nothing of it was changed.")),
                    )
                }
        }.onFailure { failed ->
            adding +=
                Adding(
                    nothing().found,
                    downloadOutcomes = listOf(DownloadOutcome(name, download.strategy_name, RunStatus.FAILED)),
                    attention = listOf(Attention(AttentionKind.FAILED, name, failed.message ?: "It can't be read")),
                )
        }
    }
    return adding
}

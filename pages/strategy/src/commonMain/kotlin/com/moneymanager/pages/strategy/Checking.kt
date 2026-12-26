package com.moneymanager.pages.strategy

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.core.db.registerConnection
import com.moneymanager.core.engine.ImportReport
import com.moneymanager.core.engine.ImportRequest
import com.moneymanager.core.engine.keep
import com.moneymanager.core.engine.previewRequest
import com.moneymanager.core.imports.changeOnCopy
import com.moneymanager.core.imports.previewOnCopy
import com.moneymanager.core.model.AccountRecord
import com.moneymanager.core.strategy.Download
import com.moneymanager.core.strategy.DownloadFile
import com.moneymanager.core.strategy.FileReading
import com.moneymanager.core.strategy.OpenedFile
import com.moneymanager.core.strategy.Sample
import com.moneymanager.core.strategy.SourceFile
import com.moneymanager.core.strategy.Strategy
import com.moneymanager.core.strategy.StrategyFiles
import com.moneymanager.core.strategy.StrategyJson
import com.moneymanager.core.strategy.askingForAccount
import com.moneymanager.core.strategy.compareReadings
import com.moneymanager.core.strategy.connections
import com.moneymanager.core.strategy.itemsByRequest
import com.moneymanager.core.strategy.keptResponses
import com.moneymanager.core.strategy.read
import com.moneymanager.core.strategy.readFile
import com.moneymanager.core.strategy.readStoredDownload
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import kotlin.time.Instant

/** How the draft reads one file that the strategy read, beside how the saved one does. */
data class FileCheck(
    val name: String,
    val says: String,
    val differs: Boolean,
)

/** Every file that was read with the strategy, compared one after another. */
data class AllFilesView(
    val total: Int,
    val files: List<FileCheck> = emptyList(),
) {
    val running: Boolean get() = files.size < total

    val summary: String
        get() {
            val differing = files.count { it.differs }
            val done = if (running) "${files.size} of $total files" else count(total, "file")
            return when {
                total == 0 -> "No file was read with this"
                differing == 0 -> "$done: ${if (running) "none differs yet" else "all read the same"}"
                else -> "$done: $differing ${if (differing == 1) "differs" else "differ"}"
            }
        }
}

/** Looks at what a draft does beyond the sample: to every file that was read, and to the database. */
class FileChecking internal constructor(
    private val pages: EditorPages,
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<EditorState>,
    private val dispatcher: CoroutineDispatcher,
) {
    private var checking: Job? = null

    /** Compares every file that was read with the strategy, however many there are. */
    fun checkAll() {
        val current = state.value
        val draft = current.draft ?: return
        val saved = current.saved ?: return
        checking?.cancel()
        checking =
            scope.launch {
                val read = pages.readWith(current.name)
                state.update { it.copy(allFiles = AllFilesView(read.size)) }
                for (sample in read) {
                    val found = withContext(dispatcher) { check(sample, saved, draft) }
                    state.update { it.copy(allFiles = it.allFiles?.let { all -> all.copy(files = all.files + found) }) }
                }
            }
    }

    fun closeAll() {
        checking?.cancel()
        state.update { it.copy(allFiles = null) }
    }

    private suspend fun check(
        choice: SampleChoice,
        saved: Strategy,
        draft: Strategy,
    ): FileCheck =
        try {
            val download = pages.download(choice)
            val file = if (download == null) pages.file(choice) else null
            val sampled: (suspend (Strategy) -> Sample)? =
                when {
                    download != null -> {
                        { download.sample(it) }
                    }

                    file != null -> {
                        { file.sampled(it) }
                    }

                    else -> {
                        null
                    }
                }
            if (sampled == null) {
                FileCheck(choice.name, "It isn't kept", differs = false)
            } else {
                val before = sampled(saved)
                val after = sampled(draft)
                val rows = after.sheets.flatMap { it.cells.keys }
                val summary = ChangesView(compareReadings(before.output, after.output, rows)).summary
                FileCheck(choice.name, summary ?: "Reads the same", differs = summary != null)
            }
        } catch (refusal: IllegalArgumentException) {
            FileCheck(choice.name, refusal.message ?: "It can't be read", differs = true)
        } catch (refusal: UnsupportedOperationException) {
            FileCheck(choice.name, refusal.message ?: "It can't be read here", differs = true)
        }

    /** The report of adding the sample as the draft reads it. Nothing is saved: the report can only be put away. */
    fun wouldAdd(sample: AddedSample) {
        val draft = state.value.draft ?: return
        val typed = typedAccount(state.value.account)
        state.update { it.copy(workingOut = true, wouldAdd = null, notice = null) }
        scope.launch {
            try {
                val report = withContext(dispatcher) { preview(sample, draft, typed) }
                state.update { it.copy(wouldAdd = report) }
            } catch (refusal: IllegalArgumentException) {
                state.update { it.copy(notice = refusal.message ?: "It can't be read") }
            } finally {
                state.update { it.copy(workingOut = false) }
            }
        }
    }

    private suspend fun preview(
        sample: AddedSample,
        draft: Strategy,
        typed: AccountRecord?,
    ): ImportReport =
        when (sample) {
            is AddedSample.File -> previewFile(sample.file, draft, typed)
            is AddedSample.KeptDownload -> previewKept(sample.source, draft)
            is AddedSample.DownloadedFile -> previewDownloaded(sample.content, draft)
        }

    private suspend fun previewFile(
        file: SourceFile,
        draft: Strategy,
        typed: AccountRecord?,
    ): ImportReport {
        val account = file.account ?: typed
        val told = SourceFile(file.name, file.bytes, account, file.typed)
        val reading = readFile(told, Clock.System.now(), listOf(draft)).askingForAccount(account)
        val batch =
            when (reading) {
                is FileReading.Read -> reading.file
                is FileReading.CannotRead -> throw IllegalArgumentException(reading.reason)
                else -> throw IllegalArgumentException("The draft doesn't fit ${file.name}")
            }
        return pages.ledger.previewOnCopy(ImportRequest(files = listOf(batch), time = pages.stamp())).report
    }

    /** A download that the database has, read again from its kept responses. */
    private suspend fun previewKept(
        source: Long,
        draft: Strategy,
    ): ImportReport {
        val database = pages.ledger.database
        val kept =
            requireNotNull(
                database.downloadsQueries
                    .downloadsToReadAgain()
                    .awaitAsList()
                    .firstOrNull { it.source_id == source },
            ) {
                "The download is gone"
            }
        val connection = database.connections(removed = true).single { it.id == kept.connection_id }
        val batch =
            database.readStoredDownload(
                connection.copy(strategy = draft),
                source,
                kept.download_key,
                Instant.parse(kept.produced_at),
            )
        return pages.ledger.previewOnCopy(ImportRequest(downloads = listOf(batch), time = pages.stamp())).report
    }

    /** A download file, added on a copy of the database for the connection that it names. */
    private suspend fun previewDownloaded(
        file: DownloadFile.Content,
        draft: Strategy,
    ): ImportReport =
        pages.ledger
            .changeOnCopy { copy ->
                StrategyFiles(copy).add(StrategyJson.write(draft))
                copy.registerConnection(
                    file.connection,
                    copy.strategiesQueries
                        .strategyByName(draft.name)
                        .awaitAsOne()
                        .id,
                )
                val connection = copy.connections().single { it.name.equals(file.connection.trim(), ignoreCase = true) }
                val earlier =
                    copy.strategiesQueries
                        .downloadsForConnection(connection.id)
                        .awaitAsList()
                        .flatMap { copy.keptResponses(it) }
                val batch =
                    connection.copy(strategy = draft).read(
                        Download(DownloadFile.exchanges(file), file.coverage.mapValues { Instant.parse(it.value) }, emptyList()),
                        Instant.parse(file.producedAt),
                        draft.itemsByRequest(earlier),
                        file.key,
                    )
                copy.keep(downloads = listOf(batch))
                copy.previewRequest(ImportRequest(downloads = listOf(batch), time = pages.stamp()))
            }.report

    fun closeReport() = state.update { it.copy(wouldAdd = null) }
}

/** A sample that can be added: what its report is of. */
sealed interface AddedSample {
    class File(
        val file: SourceFile,
    ) : AddedSample

    class KeptDownload(
        val source: Long,
    ) : AddedSample

    class DownloadedFile(
        val content: DownloadFile.Content,
    ) : AddedSample
}

private suspend fun OpenedFile.sampled(strategy: Strategy): Sample {
    // A file that says no account is read as one whose account was chosen.
    val account: AccountRecord = file.account ?: SAMPLE_ACCOUNT
    return sample(strategy, account)
}

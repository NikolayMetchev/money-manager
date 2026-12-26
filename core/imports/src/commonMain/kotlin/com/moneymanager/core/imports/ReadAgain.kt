package com.moneymanager.core.imports

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.core.engine.FileBatch
import com.moneymanager.core.engine.ImportRequest
import com.moneymanager.core.engine.RequestStatus
import com.moneymanager.core.engine.applyRequest
import com.moneymanager.core.model.AccountRecord
import com.moneymanager.core.model.ChangeStamp
import com.moneymanager.core.model.Fact
import com.moneymanager.core.queries.FolderEntry
import com.moneymanager.core.strategy.ACCOUNT_NOT_CHOSEN
import com.moneymanager.core.strategy.FileReading
import com.moneymanager.core.strategy.SourceFile
import com.moneymanager.core.strategy.Strategy
import com.moneymanager.core.strategy.readFile
import com.moneymanager.coroutines.runCatchingCancellable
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
 * Reads the stored files again with the strategies as they are now, each with the strategy and the account it had. Only
 * what changed is written. [folders] limits it to the files found in them, and is every file when null.
 */
suspend fun ImportRun.readAgain(
    scope: TaskScope,
    folders: List<FolderEntry>?,
    clock: () -> Instant = { Clock.System.now() },
) {
    val wanted = folders?.flatMap { sourcesIn(it.id) }?.toSet()
    val stored =
        database.filesQueries
            .filesToReadAgain()
            .awaitAsList()
            .map { StoredFile(it.source_id, it.name, it.checksum, Instant.parse(it.produced_at)) }
            .filter { wanted == null || it.source in wanted }
    val strategies = fileStrategies()
    val used =
        database.ledgerQueries
            .sourceStrategies()
            .awaitAsList()
            .associate { it.checksum to it.strategy }
    val read = mutableListOf<FileBatch>()
    for ([index, file] in stored.withIndex()) {
        scope.report("File ${index + 1} of ${stored.size}", index.toFloat() / stored.size)
        runCatchingCancellable {
            reread(file, used[file.checksum], strategies)?.let { read += it }
        }.onFailure { failed ->
            files += FileOutcome(null, file.name, RunStatus.FAILED)
            needs(AttentionKind.FILE, file.name, failed.message ?: "It can't be read")
        }
    }
    scope.report("Saving")
    saveAgain(read, ChangeStamp(clock(), device))
}

private suspend fun ImportRun.saveAgain(
    read: List<FileBatch>,
    time: ChangeStamp,
) {
    if (read.isEmpty()) return
    val together = database.applyRequest(ImportRequest(files = read, time = time))
    if (together.status == RequestStatus.SAVED) {
        saved(together)
        together.sources.forEach { fileRead(null, it) }
        return
    }
    for (file in read) {
        val alone = database.applyRequest(ImportRequest(files = listOf(file), time = time))
        if (alone.status == RequestStatus.SAVED) {
            saved(alone)
            alone.sources.forEach { fileRead(null, it) }
        } else {
            files += FileOutcome(null, file.fileName, RunStatus.FAILED)
            needs(AttentionKind.FAILED, file.fileName, problemsOf(alone) ?: "It was refused")
        }
    }
}

private suspend fun ImportRun.reread(
    file: StoredFile,
    strategyName: String?,
    strategies: List<Strategy>,
): FileBatch? {
    val own = strategies.filter { it.name.equals(strategyName, ignoreCase = true) }
    if (strategyName != null && own.isEmpty()) {
        files += FileOutcome(null, file.name, RunStatus.NO_STRATEGY)
        return null
    }
    // A person may have chosen it among several, so its own strategy isn't asked whether it still fits best.
    val candidates =
        own.map { it.copy(recognise = it.recognise?.copy(conditions = emptyList())) }.ifEmpty { strategies }
    val account =
        accountOf(file.source)
            ?.let { AccountRecord(listOf(Fact(database.entitiesQueries.entityName(it).awaitAsOne())), emptyList()) }
    val bytes = database.filesQueries.originalFile(file.source).awaitAsOne()
    val source = SourceFile(file.name, bytes, account, typedPages(file.source))
    val reason =
        when (val reading = readFile(source, file.producedAt, candidates)) {
            is FileReading.Read -> {
                return reading.file.takeUnless { keptBack(file, it) }
            }

            is FileReading.CannotRead -> {
                reading.reason
            }

            FileReading.NotRecognised -> {
                "No strategy fits it any more"
            }

            is FileReading.Several -> {
                "Several strategies fit: ${reading.strategies.joinToString()}"
            }
        }
    files += FileOutcome(null, file.name, RunStatus.FAILED)
    needs(AttentionKind.FILE, file.name, reason)
    return null
}

/** The account a person chose for the file, else the one that all its own lines are on. */
private suspend fun ImportRun.accountOf(source: Long): Long? =
    database.strategiesQueries.chosenAccount(source).awaitAsOneOrNull()
        ?: database.strategiesQueries
            .ownLineAccounts(source)
            .awaitAsList()
            .singleOrNull()

/** Holds back a reading that would lose what was read before, and says so. */
private suspend fun ImportRun.keptBack(
    file: StoredFile,
    read: FileBatch,
): Boolean {
    val lost = database.lostRows(file.source, read) ?: return false
    val unknown =
        if (read.batch.unread.any { it.reason == ACCOUNT_NOT_CHOSEN }) {
            " The account that was chosen for it isn't recorded."
        } else {
            ""
        }
    files += FileOutcome(null, file.name, RunStatus.HELD, unread = read.batch.unread.size)
    needs(AttentionKind.UNREAD, file.name, "$lost. Nothing of it was changed.$unknown")
    return true
}

private suspend fun ImportRun.typedPages(source: Long): Map<Int, List<String>> {
    val latest =
        database.filesQueries
            .readings(source)
            .awaitAsList()
            .lastOrNull() ?: return emptyMap()
    val typed =
        database.filesQueries
            .pdfPages(latest)
            .awaitAsList()
            .filter { it.method == "TYPED" }
            .map { it.page }
            .toSet()
    return database.filesQueries
        .pdfLines(latest)
        .awaitAsList()
        .filter { it.page in typed }
        .groupBy({ it.page.toInt() }, { it.text })
}

private suspend fun ImportRun.sourcesIn(folder: Long): List<Long> =
    database.importFoldersQueries
        .filesInFolder(folder)
        .awaitAsList()
        .mapNotNull { database.importFoldersQueries.folderFileSource(it.id).awaitAsOneOrNull() }

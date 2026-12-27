package com.moneymanager.importdirectory

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.apiimporter.connections
import com.moneymanager.apiimporter.readStoredDownload
import com.moneymanager.csvimporter.OpenedFile
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.SourceRow
import kotlin.time.Instant

/** The rule of a strategy that left a row or an item out. */
data class LeftOut(
    val strategy: String,
    /** What the rule says, else its name. */
    val reason: String,
    /** Counted from 1. Null where the reading doesn't say which rule it was. */
    val rule: Int?,
)

/** What a strategy leaves out of a stored source: the rows of a file, or the items of a download by request and path. */
class LeftOutOf(
    val rows: Map<SourceRow, LeftOut> = emptyMap(),
    val items: Map<Pair<Long, String>, LeftOut> = emptyMap(),
)

/**
 * What the strategy that read [source] leaves out of it, found by reading what was kept again with the strategy as it is
 * now. Nothing is saved. Null if the source was never read by a strategy that is still there.
 */
suspend fun LedgerDatabase.leftOutOf(source: Long): LeftOutOf? {
    val download =
        read.downloadsQueries
            .downloadsToReadAgain()
            .awaitAsList()
            .firstOrNull { it.source_id == source }
    if (download != null) {
        val connection = connections(removed = true).firstOrNull { it.id == download.connection_id } ?: return null
        val batch = readStoredDownload(connection, source, download.download_key, Instant.parse(download.produced_at))
        val requests =
            read.downloadsQueries
                .storedDownloadRequests(source)
                .awaitAsList()
                .map { it.id }
        val items =
            batch.skipped.entries
                .mapNotNull { [row, reason] ->
                    val place = batch.items[row] ?: return@mapNotNull null
                    val request = requests.getOrNull(place.response) ?: return@mapNotNull null
                    (request to place.path) to LeftOut(download.strategy_name, reason, null)
                }.toMap()
        return LeftOutOf(items = items)
    }
    val file =
        read.filesQueries
            .filesToReadAgain(with_kept = 1L)
            .awaitAsList()
            .firstOrNull { it.source_id == source } ?: return null
    val used =
        read.ledgerQueries
            .sourceStrategies()
            .awaitAsList()
            .firstOrNull { it.checksum == file.checksum }
            ?.strategy ?: return null
    val strategy = fileStrategies().firstOrNull { it.name.equals(used, ignoreCase = true) } ?: return null
    val account =
        chosenOrOwnAccount(source)?.let {
            AccountRecord(
                listOf(
                    Fact(
                        read.entitiesQueries
                            .entityName(it)
                            .awaitAsOneOrNull()
                            .orEmpty(),
                    ),
                ),
                emptyList(),
            )
        }
    val bytes = read.filesQueries.originalFile(source).awaitAsOneOrNull() ?: return null
    // A person may have chosen it among several, so it isn't asked whether it still fits best.
    val own = strategy.copy(recognise = strategy.recognise?.copy(conditions = emptyList()))
    val output = OpenedFile(SourceFile(file.name, bytes, account, typedPages(source))).sample(own).output
    val rules =
        output.trace
            ?.rows
            .orEmpty()
            .flatMap { trace -> trace.skippedBy?.let { rule -> trace.rows.map { it to rule + 1 } }.orEmpty() }
            .toMap()
    return LeftOutOf(rows = output.skipped.entries.associate { [row, reason] -> row to LeftOut(strategy.name, reason, rules[row]) })
}

/** The account a person chose for the file, else the one that all its own lines are on. */
internal suspend fun LedgerDatabase.chosenOrOwnAccount(source: Long): Long? =
    read.strategiesQueries.chosenAccount(source).awaitAsOneOrNull()
        ?: read.strategiesQueries
            .ownLineAccounts(source)
            .awaitAsList()
            .singleOrNull()

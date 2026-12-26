package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.model.SourceKey

enum class RequestStatus {
    /** A preview that can be confirmed. */
    READY,

    /** Saved, as one change, or nothing to save. */
    SAVED,

    /** Something in the request is wrong, so none of it was saved. */
    REFUSED,

    /** The database changed after the preview: nothing was saved, and the request needs a fresh preview. */
    STALE,
}

/** What reading a request did to one source's records. Records of a removed source are gone. */
data class SourceReport(
    val source: SourceKey,
    val name: String,
    val new: Int,
    val changed: Int,
    val gone: Int,
    val same: Int,
    val unreadRows: Int,
)

data class SetAsideRecord(
    val record: Long,
    val reason: String,
)

/** All a screen or the command line needs, for a preview and a real save alike. */
data class ImportReport(
    val status: RequestStatus,
    /** Why the request was refused. */
    val problems: List<String> = emptyList(),
    val sources: List<SourceReport> = emptyList(),
    val transactionsMade: List<Long> = emptyList(),
    val transactionsChanged: List<Long> = emptyList(),
    val transactionsRemoved: List<Long> = emptyList(),
    val setAside: List<SetAsideRecord> = emptyList(),
    val matchSuggestions: List<MatchSuggestion> = emptyList(),
    val accountSuggestions: List<AccountSuggestion> = emptyList(),
    /** Decisions whose record or line is gone, waiting for a person. */
    val decisionsForReview: List<Long> = emptyList(),
    /** An unexpected one is often a name or a code that wasn't recognised. */
    val newAccounts: List<String> = emptyList(),
    val newAssets: List<String> = emptyList(),
    /** Records of a comparison that a newer source of it now decides, and that no longer count. */
    val comparisonRecordsHidden: List<Long> = emptyList(),
    /** Whether anything was, or would be, written. */
    val changed: Boolean = false,
)

internal fun refusedReport(refused: IllegalArgumentException) =
    ImportReport(RequestStatus.REFUSED, problems = listOf(refused.message ?: "The request is not valid"))

internal fun staleReport() = ImportReport(RequestStatus.STALE, problems = listOf("The database changed after the preview"))

internal class Snapshot(
    val mark: String,
    val sources: Map<SourceKey, SourceState>,
    val transactions: Map<Long, String>,
    val accounts: Map<Long, String>,
    val assets: Map<Long, String>,
    val compared: Set<Long>,
)

internal class SourceState(
    val name: String,
    val records: Map<Long, String>,
    val unread: Int,
)

internal suspend fun MoneyManagerDatabase.mark(): String = this.ledgerQueries.mark().awaitAsOne()

internal suspend fun MoneyManagerDatabase.snapshot(): Snapshot {
    val queries = this.reportQueries
    val lines =
        queries.reportRecordLines().awaitAsList().groupBy({ it.record_id }, { "${it.standing} ${it.account} ${it.asset} ${it.amount}" })
    val records = queries.reportRecords().awaitAsList().groupBy { it.source_id }
    val sources =
        queries.reportSources().awaitAsList().associate { source ->
            val fingerprints =
                records[source.source_id].orEmpty().associate { record ->
                    record.id to "${record.event_date}|${record.description}|${lines[record.id].orEmpty().joinToString(";")}"
                }
            SourceKey(source.checksum) to SourceState(source.name, fingerprints, source.unread.toInt())
        }
    val legs = queries.reportLegs().awaitAsList().groupBy({ it.transaction_id }, { "${it.account} ${it.asset} ${it.amount}" })
    val transactions =
        queries.reportTransactions().awaitAsList().associate {
            it.id to "${it.event_date}|${it.description}|${it.voided}|${legs[it.id].orEmpty().joinToString(";")}"
        }
    val entities = queries.reportEntities().awaitAsList()
    return Snapshot(
        this.mark(),
        sources,
        transactions,
        entities.filter { it.kind == "ACCOUNT" }.associate { it.id to it.name },
        entities.filter { it.kind == "ASSET" }.associate { it.id to it.name },
        this.reconciliationQueries
            .allComparisons()
            .awaitAsList()
            .flatMap { comparison ->
                // A record a newer copy carries still counts, through the copy.
                this.comparisonState(comparison.id).let { state -> state.visible.flatMap { state.lineage(it.id) } }
            }.toSet(),
    )
}

internal suspend fun MoneyManagerDatabase.report(
    status: RequestStatus,
    before: Snapshot,
    after: Snapshot,
    request: ImportRequest,
): ImportReport {
    // What was typed is no file, so it isn't counted as one.
    val changed = request.sourceChanges.keys.filterNot { it.isTyped }
    val named = request.files.map { it.batch.source } + request.downloads.map { it.batch.source } + changed
    val suggestions = suggestions()
    val sources =
        (before.sources.keys + after.sources.keys + named)
            .distinct()
            .mapNotNull { key -> sourceReport(key, before.sources[key], after.sources[key], key in named) }
    return ImportReport(
        status = status,
        sources = sources,
        transactionsMade = (after.transactions.keys - before.transactions.keys).sorted(),
        transactionsChanged =
            after.transactions
                .filter { [id, fingerprint] -> before.transactions[id]?.let { it != fingerprint } == true }
                .keys
                .sorted(),
        transactionsRemoved = (before.transactions.keys - after.transactions.keys).sorted(),
        setAside =
            this.ledgerQueries
                .setAsideRecords()
                .awaitAsList()
                .map { SetAsideRecord(it.record_id, it.reason) },
        matchSuggestions = suggestions.matches,
        accountSuggestions = suggestions.accounts,
        decisionsForReview =
            this.decisionsQueries
                .decisionsForReview()
                .awaitAsList()
                .map { it.decision_id },
        newAccounts = (after.accounts - before.accounts.keys).values.sorted(),
        newAssets = (after.assets - before.assets.keys).values.sorted(),
        comparisonRecordsHidden =
            (before.compared - after.compared)
                .filter { record -> after.sources.values.any { record in it.records } }
                .sorted(),
        changed = after.mark != before.mark,
    )
}

private fun sourceReport(
    key: SourceKey,
    before: SourceState?,
    after: SourceState?,
    named: Boolean,
): SourceReport? {
    val old = before?.records.orEmpty()
    val new = after?.records.orEmpty()
    val kept = old.keys intersect new.keys
    val changed = kept.count { old[it] != new[it] }
    val report =
        SourceReport(
            key,
            after?.name ?: before?.name ?: key.value,
            new = (new.keys - old.keys).size,
            changed = changed,
            gone = (old.keys - new.keys).size,
            same = kept.size - changed,
            unreadRows = after?.unread ?: 0,
        )
    val differs = report.new + report.changed + report.gone > 0 || before?.unread != after?.unread
    return report.takeIf { named || differs }
}

/** For a caller with nobody to show a refusal to: a refused or stale request is an error. */
fun ImportReport.requireSaved(): ImportReport =
    also { check(status == RequestStatus.SAVED) { "The request was not saved: ${problems.joinToString()}" } }

package com.moneymanager.core.imports

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.core.db.Ledger
import com.moneymanager.core.db.LedgerLockedException
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.engine.ImportReport
import com.moneymanager.core.engine.RequestStatus
import com.moneymanager.core.engine.SourceReport
import com.moneymanager.core.strategy.StoredStrategy
import com.moneymanager.core.strategy.Strategy
import com.moneymanager.core.strategy.StrategyFiles
import com.moneymanager.core.strategy.builtInStrategies

/**
 * One run of adding, downloading or reading again, by any front end: it collects what happened and what a person has to
 * settle. Make one for a run, call what is wanted, then take the [outcome].
 */
class ImportRun private constructor(
    internal val database: MoneyManagerDatabase,
    private val setAsideBefore: Set<Long>,
    private val decisionsBefore: Set<Long>,
) {
    internal val folders = mutableListOf<FolderOutcome>()
    internal val files = mutableListOf<FileOutcome>()
    internal val downloads = mutableListOf<DownloadOutcome>()
    private val attention = mutableListOf<Attention>()
    private val made = mutableSetOf<Long>()
    private val changed = mutableSetOf<Long>()
    private val removed = mutableSetOf<Long>()
    private var matchSuggestions = 0
    private var accountSuggestions = 0

    internal fun needs(
        kind: AttentionKind,
        subject: String,
        reason: String,
    ) {
        attention += Attention(kind, subject, reason)
    }

    internal fun saved(report: ImportReport) {
        made += report.transactionsMade
        changed += report.transactionsChanged
        removed += report.transactionsRemoved
        // Suggestions are worked out over the whole database, so the latest report has them all.
        if (report.changed) {
            matchSuggestions = report.matchSuggestions.size
            accountSuggestions = report.accountSuggestions.size
        }
    }

    internal fun fileRead(
        folder: String?,
        report: SourceReport,
    ) {
        val status =
            when {
                report.new + report.changed + report.gone == 0 -> RunStatus.UNCHANGED
                report.changed + report.gone + report.same == 0 -> RunStatus.ADDED
                report.new + report.changed + report.same == 0 -> RunStatus.REMOVED
                else -> RunStatus.CHANGED
            }
        files +=
            FileOutcome(folder, report.name, status, report.new, report.changed, report.gone, report.same, report.unreadRows)
        if (report.unreadRows > 0) {
            needs(AttentionKind.UNREAD, report.name, "${report.unreadRows} row(s) couldn't be read")
        }
    }

    /** The strategies for files: this database's, and the built-in ones that it has none of the same name of. */
    internal suspend fun fileStrategies(): List<Strategy> {
        val own =
            StrategyFiles(database)
                .stored()
                .filterIsInstance<StoredStrategy.Readable>()
                .map { it.strategy }
        val names = own.map { it.name.lowercase() }.toSet()
        return (own + builtInStrategies.filter { it.name.lowercase() !in names })
            .filter { it.api == null && it.recognise != null }
    }

    suspend fun outcome(): ImportOutcome {
        database.ledgerQueries
            .setAsideRecords()
            .awaitAsList()
            .filter { it.record_id !in setAsideBefore }
            .forEach { needs(AttentionKind.SET_ASIDE, "record ${it.record_id}", it.reason) }
        val decisions = decisions() - decisionsBefore
        if (decisions.isNotEmpty()) {
            needs(AttentionKind.DECISION, "decisions", "${decisions.size} decision(s) no longer have their record")
        }
        return ImportOutcome(
            folders.toList(),
            files.toList(),
            downloads.toList(),
            (made - removed).size,
            (changed - made - removed).size,
            (removed - made).size,
            matchSuggestions,
            accountSuggestions,
            attention.toList(),
        )
    }

    private suspend fun decisions(): Set<Long> =
        database.decisionsQueries
            .decisionsForReview()
            .awaitAsList()
            .map { it.decision_id }
            .toSet()

    internal fun problemsOf(report: ImportReport): String? =
        report.problems.joinToString().takeIf { report.status == RequestStatus.REFUSED || report.status == RequestStatus.STALE }

    companion object {
        /** Fails with [LedgerLockedException] on a database that can't be changed, before anything is fetched. */
        suspend fun start(ledger: Ledger): ImportRun {
            ledger.writeLock?.let { throw LedgerLockedException(it) }
            val database = ledger.database
            return ImportRun(
                database,
                database.ledgerQueries
                    .setAsideRecords()
                    .awaitAsList()
                    .map { it.record_id }
                    .toSet(),
                database.decisionsQueries
                    .decisionsForReview()
                    .awaitAsList()
                    .map { it.decision_id }
                    .toSet(),
            )
        }
    }
}

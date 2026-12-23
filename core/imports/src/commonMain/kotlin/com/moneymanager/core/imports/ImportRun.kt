package com.moneymanager.core.imports

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.core.db.Ledger
import com.moneymanager.core.db.LedgerLockedException
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.engine.ImportReport
import com.moneymanager.core.engine.RequestStatus
import com.moneymanager.core.engine.SourceReport
import com.moneymanager.core.engine.suggestions
import com.moneymanager.core.model.Device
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
    val device: Device,
    private val setAsideBefore: Set<Long>,
    private val decisionsBefore: Set<Long>,
    /** Where a preview takes its copy from. Without one it is worked out in [database] itself. */
    internal val ledger: Ledger?,
) {
    internal val folders = mutableListOf<FolderOutcome>()
    internal val files = mutableListOf<FileOutcome>()
    internal val downloads = mutableListOf<DownloadOutcome>()
    private val attention = mutableListOf<Attention>()
    private val made = mutableSetOf<Long>()
    private val changed = mutableSetOf<Long>()
    private val removed = mutableSetOf<Long>()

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
    }

    internal fun fileRead(
        folder: String?,
        report: SourceReport,
    ) {
        files +=
            FileOutcome(
                folder,
                report.name,
                report.status(),
                report.new,
                report.changed,
                report.gone,
                report.same,
                report.unreadRows,
            )
        if (report.unreadRows > 0) {
            needs(AttentionKind.UNREAD, report.name, "${report.unreadRows} row(s) couldn't be read")
        }
    }

    /** The strategies for files: this database's, and the built-in ones that it neither has under the same name nor removed. */
    internal suspend fun fileStrategies(): List<Strategy> = database.fileStrategies()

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
        val waiting = database.suggestions()
        return ImportOutcome(
            folders.toList(),
            files.toList(),
            downloads.toList(),
            (made - removed).size,
            (changed - made - removed).size,
            (removed - made).size,
            waiting.matches.size,
            waiting.accounts.size,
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
        suspend fun start(
            ledger: Ledger,
            device: Device,
        ): ImportRun {
            ledger.writeLock?.let { throw LedgerLockedException(it) }
            return on(ledger.database, device, ledger)
        }

        /** Of a database that is known to take changes. */
        internal suspend fun on(
            database: MoneyManagerDatabase,
            device: Device,
            ledger: Ledger? = null,
        ): ImportRun =
            ImportRun(
                database,
                device,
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
                ledger,
            )
    }
}

/** What became of a source, by what happened to its records. */
internal fun SourceReport.status(): RunStatus =
    when {
        new + changed + gone == 0 -> RunStatus.UNCHANGED
        changed + gone + same == 0 -> RunStatus.ADDED
        new + changed + same == 0 -> RunStatus.REMOVED
        else -> RunStatus.CHANGED
    }

/** The strategies for files of this database. */
internal suspend fun MoneyManagerDatabase.fileStrategies(): List<Strategy> {
    val stored = StrategyFiles(this).stored()
    val own = stored.filterIsInstance<StoredStrategy.Readable>().map { it.strategy }
    // One that can't be read keeps its name: the built-in one would read the files differently without a word.
    val names =
        queriesQueries
            .strategyList()
            .awaitAsList()
            .map { it.name.lowercase() }
            .toSet()
    return (own + builtInStrategies.filter { it.name.lowercase() !in names })
        .filter { it.api == null && it.recognise != null }
}

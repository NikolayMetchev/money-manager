package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.writer.write
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.importengineapi.ImportReport
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importengineapi.staleReport
import com.moneymanager.tasks.step

/**
 * The revision of the matching rules. Raise it with any change to the engine that can work records out differently, or ask
 * other questions about them, so that a database is worked out again, once, by the first version that has it (history.md,
 * "When the app improves").
 */
const val MATCHING_RULES: Int = 8

/** What opening a database for writing finds. */
sealed interface RulesOpening {
    /** It can be changed. */
    data object Ready : RulesOpening

    /** These rules work some transactions out differently. Until a person accepts the report, the database is only read. */
    class Improved internal constructor(
        val report: ImportReport,
        private val database: LedgerDatabase,
        private val appVersion: String,
        private val at: ChangeStamp,
        private val mark: String,
        private val rules: Int,
    ) : RulesOpening {
        /** Saves exactly what the report shows. If anything was saved since, nothing is, and the report asks for a fresh look. */
        suspend fun accept(): ImportReport =
            database.transactionWithResult {
                if (database.mark() != mark) return@transactionWithResult staleReport()
                database.workOutAgain(appVersion, at, rules, RequestStatus.SAVED)
            }
    }

    /** A newer version worked the database out with rules this one doesn't have. It can read it, and must be updated to change it. */
    data class TooOld(
        val rules: Int,
    ) : RulesOpening
}

/**
 * Opens a database for writing with [appVersion]. A database worked out with older rules is worked out again, as one change:
 * the report is shown first, unless nothing comes out differently. Decisions still hold.
 */
suspend fun LedgerDatabase.openForWriting(
    appVersion: String,
    at: ChangeStamp,
    rules: Int = MATCHING_RULES,
): RulesOpening {
    require(appVersion.isNotBlank()) { "An app version is required" }
    return transactionWithResult {
        openWithoutWorking(rules) ?: run {
            val mark = mark()
            val report = workOutAgain(appVersion, at, rules, RequestStatus.READY)
            if (report.differs()) rollback(RulesOpening.Improved(report, this@openForWriting, appVersion, at, mark, rules))
            RulesOpening.Ready
        }
    }
}

/** What [openForWriting] finds without working anything out, or null when only working the records out again tells. */
suspend fun LedgerDatabase.openWithoutWorking(rules: Int = MATCHING_RULES): RulesOpening? {
    val recorded = recordedRules()
    return when {
        recorded == rules -> RulesOpening.Ready
        recorded != null && recorded > rules -> RulesOpening.TooOld(recorded)
        recorded == null && !read.decisionsQueries.anyChange().awaitAsOne() -> RulesOpening.Ready
        else -> null
    }
}

/** Which app version worked a change out again, for history to say "Money Manager 2.3.0 worked these out again". */
suspend fun LedgerDatabase.workedOutAgainBy(change: Long): String? = read.decisionsQueries.changeAppVersion(change).awaitAsOneOrNull()

/**
 * Starts the change that a write saves, refusing it while the database was worked out with other rules than these. The first
 * change of a database records the rules it is worked out with. Every step of a request writes in the change that the first
 * of them started.
 */
internal suspend fun LedgerDatabase.newChange(
    at: ChangeStamp,
    rules: Int = MATCHING_RULES,
): Long {
    val request = requestChange()
    request?.id?.let { return it }
    val recorded = recordedRules()
    val first = recorded == null && !read.decisionsQueries.anyChange().awaitAsOne()
    require(first || recorded == null || recorded <= rules) {
        "A newer version of Money Manager changed this database. Update the app to change it"
    }
    require(first || recorded == rules) { "Money Manager works some transactions out differently now. Accept its report first" }
    val change = insertChange(at)
    if (first) write.decisionsQueries.saveChangeRules(change, rules.toLong())
    request?.id = change
    return change
}

/** A device is known to a database from the first change that it makes. */
private suspend fun LedgerDatabase.insertChange(at: ChangeStamp): Long {
    write.importFoldersQueries.registerDevice(at.device.installation, at.device.name)
    val device =
        read.importFoldersQueries
            .deviceByInstallation(at.device.installation)
            .awaitAsOne()
            .id
    write.ledgerQueries.insertChange(at.time.toString(), device)
    return read.ledgerQueries.lastId().awaitAsOne()
}

private suspend fun LedgerDatabase.recordedRules(): Int? =
    read.decisionsQueries
        .latestRules()
        .awaitAsOneOrNull()
        ?.toInt()

private suspend fun LedgerDatabase.workOutAgain(
    appVersion: String,
    at: ChangeStamp,
    rules: Int,
    status: RequestStatus,
): ImportReport {
    val before = snapshot()
    val change = insertChange(at)
    // The rules say which account a line is about too, and matching reads what they said.
    step("Recognising accounts and assets") {
        refreshAccountRecognition(change)
        refreshAssetRecognition(change)
    }
    val worked = concludeAll()
    write.decisionsQueries.saveChangeRules(change, rules.toLong())
    if (worked.counted.isNotEmpty() || before.transactions.isNotEmpty()) write.decisionsQueries.insertAppVersionChange(change, appVersion)
    replaceConclusions(worked.counted, change)
    dropUnalteredVersions(change)
    keepSuggestions(worked)
    return report(status, before, snapshot(), ImportRequest(time = at))
}

private fun ImportReport.differs(): Boolean =
    transactionsMade.isNotEmpty() || transactionsChanged.isNotEmpty() || transactionsRemoved.isNotEmpty() ||
        setAside.isNotEmpty() || decisionsForReview.isNotEmpty()

package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import kotlin.time.Instant

/**
 * The revision of the matching rules. Raise it with any change to the engine that can work records out differently, or ask
 * other questions about them, so that a database is worked out again, once, by the first version that has it (history.md,
 * "When the app improves").
 */
const val MATCHING_RULES: Int = 2

/** What opening a database for writing finds. */
sealed interface Opening {
    /** It can be changed. */
    data object Ready : Opening

    /** These rules work some transactions out differently. Until a person accepts the report, the database is only read. */
    class Improved internal constructor(
        val report: ImportReport,
        private val database: MoneyManagerDatabase,
        private val appVersion: String,
        private val at: Instant,
        private val mark: String,
        private val rules: Int,
    ) : Opening {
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
    ) : Opening
}

/**
 * Opens a database for writing with [appVersion]. A database worked out with older rules is worked out again, as one change:
 * the report is shown first, unless nothing comes out differently. Decisions still hold.
 */
suspend fun MoneyManagerDatabase.openForWriting(
    appVersion: String,
    at: Instant,
    rules: Int = MATCHING_RULES,
): Opening {
    require(appVersion.isNotBlank()) { "An app version is required" }
    val recorded = recordedRules()
    return when {
        recorded == rules -> Opening.Ready
        recorded != null && recorded > rules -> Opening.TooOld(recorded)
        recorded == null && !decisionsQueries.anyChange().awaitAsOne() -> Opening.Ready
        else -> this.improve(appVersion, at, rules)
    }
}

/** Which app version worked a change out again, for history to say "Money Manager 2.3.0 worked these out again". */
suspend fun MoneyManagerDatabase.workedOutAgainBy(change: Long): String? = decisionsQueries.changeAppVersion(change).awaitAsOneOrNull()

/**
 * Starts the change that a write saves, refusing it while the database was worked out with other rules than these. The first
 * change of a database records the rules it is worked out with.
 */
internal suspend fun MoneyManagerDatabase.newChange(
    at: Instant,
    rules: Int = MATCHING_RULES,
): Long {
    val recorded = recordedRules()
    val first = recorded == null && !decisionsQueries.anyChange().awaitAsOne()
    require(first || recorded == null || recorded <= rules) {
        "A newer version of Money Manager changed this database. Update the app to change it"
    }
    require(first || recorded == rules) { "Money Manager works some transactions out differently now. Accept its report first" }
    ledgerQueries.insertChange(at.toString())
    val change = ledgerQueries.lastId().awaitAsOne()
    if (first) decisionsQueries.saveChangeRules(change, rules.toLong())
    return change
}

private suspend fun MoneyManagerDatabase.recordedRules(): Int? = decisionsQueries.latestRules().awaitAsOneOrNull()?.toInt()

/** Works everything out again and, if nothing comes out differently, records the rules without asking. */
private suspend fun MoneyManagerDatabase.improve(
    appVersion: String,
    at: Instant,
    rules: Int,
): Opening =
    transactionWithResult {
        val mark = mark()
        val report = workOutAgain(appVersion, at, rules, RequestStatus.READY)
        if (report.differs()) {
            rollback(Opening.Improved(report, this@improve, appVersion, at, mark, rules))
        } else {
            Opening.Ready
        }
    }

private suspend fun MoneyManagerDatabase.workOutAgain(
    appVersion: String,
    at: Instant,
    rules: Int,
    status: RequestStatus,
): ImportReport {
    val before = snapshot()
    val worked = concludeAll()
    ledgerQueries.insertChange(at.toString())
    val change = ledgerQueries.lastId().awaitAsOne()
    decisionsQueries.saveChangeRules(change, rules.toLong())
    if (worked.counted.isNotEmpty() || before.transactions.isNotEmpty()) decisionsQueries.insertAppVersionChange(change, appVersion)
    replaceConclusions(worked.counted, change)
    keepSuggestions(worked)
    ledgerQueries.renewMark()
    return report(status, before, snapshot(), ImportRequest(time = at))
}

private fun ImportReport.differs(): Boolean =
    transactionsMade.isNotEmpty() || transactionsChanged.isNotEmpty() || transactionsRemoved.isNotEmpty() ||
        setAside.isNotEmpty() || decisionsForReview.isNotEmpty()

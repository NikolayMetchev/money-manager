package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import kotlin.time.Instant

/** Rebuilds from saved evidence once for each engine version and records why. */
suspend fun MoneyManagerDatabase.rebuildForEngineVersion(
    version: String,
    at: Instant,
): Boolean {
    require(version.isNotBlank()) { "An engine version is required" }
    return this.transactionWithResult {
        if (decisionsQueries.latestAppVersionChange().awaitAsOneOrNull() == version) return@transactionWithResult false
        val conclusions = checkTransactions(match(recordsForMatching()).map(::conclude))
        ledgerQueries.insertChange(at.toString())
        val change = ledgerQueries.lastId().awaitAsOne()
        decisionsQueries.insertAppVersionChange(change, version)
        replaceConclusions(conclusions, change)
        ledgerQueries.renewMark()
        true
    }
}

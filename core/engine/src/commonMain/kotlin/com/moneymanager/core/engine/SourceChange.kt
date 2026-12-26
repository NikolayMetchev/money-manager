package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.core.db.eraseSourceWithHistory
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.model.SourceKey
import kotlin.time.Instant

enum class SourceChange { REMOVE, RESTORE, ERASE }

/** Changes a stored source and rebuilds conclusions from the surviving records. */
suspend fun MoneyManagerDatabase.changeFileSource(
    key: SourceKey,
    action: SourceChange,
    at: Instant,
): Boolean =
    this.transactionWithResult {
        val source: Long? =
            this@changeFileSource
                .filesQueries
                .fileByChecksum(key.value)
                .awaitAsList()
                .singleOrNull() ?: downloadsQueries.downloadByKey(key.value).awaitAsList().singleOrNull()
        if (source == null) return@transactionWithResult false
        val lifecycle = sourceLifecycleQueries
        val removed = lifecycle.isSourceRemoved(source).awaitAsOne()
        val alreadyRemoved = action == SourceChange.REMOVE && removed
        val alreadyRestored = action == SourceChange.RESTORE && !removed
        if (alreadyRemoved || alreadyRestored) {
            return@transactionWithResult false
        }

        val change = newChange(at)
        when (action) {
            SourceChange.REMOVE -> {
                lifecycle.removeSource(source, change)
                this@changeFileSource.keepDecisionsOf(source, change)
                ledgerQueries.linkChange(change, source)
            }

            SourceChange.RESTORE -> {
                lifecycle.restoreSource(source)
                ledgerQueries.linkChange(change, source)
            }

            SourceChange.ERASE -> {
                if (!removed) {
                    lifecycle.removeSource(source, change)
                    this@changeFileSource.keepDecisionsOf(source, change)
                }
            }
        }
        this@changeFileSource.refreshAccountRecognition(change)
        this@changeFileSource.refreshAssetRecognition(change)
        val worked = concludeAll()
        replaceConclusions(worked.counted, change)
        if (action == SourceChange.ERASE) {
            this@changeFileSource.eraseSourceWithHistory(source, change)
            this@changeFileSource.cleanupUnusedAccountPeople(change)
            this@changeFileSource.cleanupUnusedAssets()
        }
        this@changeFileSource.keepSuggestions(worked)
        ledgerQueries.renewMark()
        true
    }

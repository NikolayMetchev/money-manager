package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.eraseSourceWithHistory
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.importengineapi.SourceChange

/** What a person typed in one save is a source too. This is how a request asks for it, as it has no file to be known by. */
fun typedSourceKey(source: Long): SourceKey = SourceKey("$TYPED$source")

internal val SourceKey.isTyped: Boolean get() = value.startsWith(TYPED)

private const val TYPED = "typed:"

/** What a change says it did to a source. */
internal enum class SourceAction { ADDED, READ_AGAIN, REMOVED, RESTORED }

internal suspend fun LedgerDatabase.linkChange(
    change: Long,
    source: Long,
    action: SourceAction,
) = this.write.ledgerQueries.linkChange(change, source, action.name)

/** The source of what a person types in this change. */
internal suspend fun LedgerDatabase.newTypedSource(
    change: Long,
    at: ChangeStamp,
): Long {
    this.write.ledgerQueries.insertSource(at.time.toString())
    val source =
        this.read.ledgerQueries
            .lastId()
            .awaitAsOne()
    this.linkChange(change, source, SourceAction.ADDED)
    return source
}

/** Changes a stored source and rebuilds conclusions from the surviving records. */
suspend fun LedgerDatabase.changeFileSource(
    key: SourceKey,
    action: SourceChange,
    at: ChangeStamp,
): Boolean =
    this.transactionWithResult {
        val source: Long? =
            this@changeFileSource
                .read.filesQueries
                .fileByChecksum(key.value)
                .awaitAsList()
                .singleOrNull()
                ?: read.downloadsQueries
                    .downloadByKey(key.value)
                    .awaitAsList()
                    .singleOrNull()
                ?: read.sourceLifecycleQueries.typedSource(key.value).awaitAsOneOrNull()
        if (source == null) return@transactionWithResult false
        val lifecycleReads = read.sourceLifecycleQueries
        val lifecycleWrites = write.sourceLifecycleQueries
        val removed = lifecycleReads.isSourceRemoved(source).awaitAsOne()
        val alreadyRemoved = action == SourceChange.REMOVE && removed
        val alreadyRestored = action == SourceChange.RESTORE && !removed
        if (alreadyRemoved || alreadyRestored) {
            return@transactionWithResult false
        }

        val change = newChange(at)
        when (action) {
            SourceChange.REMOVE -> {
                lifecycleWrites.removeSource(source, change)
                this@changeFileSource.keepDecisionsOf(source, change)
                this@changeFileSource.linkChange(change, source, SourceAction.REMOVED)
            }

            SourceChange.RESTORE -> {
                lifecycleWrites.restoreSource(source)
                this@changeFileSource.linkChange(change, source, SourceAction.RESTORED)
            }

            SourceChange.ERASE -> {
                if (!removed) {
                    lifecycleWrites.removeSource(source, change)
                    this@changeFileSource.keepDecisionsOf(source, change)
                }
            }
        }
        this@changeFileSource.refreshAccountRecognition(change)
        this@changeFileSource.refreshAssetRecognition(change)
        this@changeFileSource.settle(change)
        if (action == SourceChange.ERASE) {
            // Its transactions are rebuilt without it before it goes.
            this@changeFileSource.settleWaiting()
            this@changeFileSource.eraseSourceWithHistory(source, change)
            this@changeFileSource.cleanupUnusedAccountPeople(change)
            this@changeFileSource.cleanupUnusedAssets()
        }
        true
    }

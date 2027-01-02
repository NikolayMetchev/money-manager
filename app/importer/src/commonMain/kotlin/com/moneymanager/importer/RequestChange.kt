package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.writer.write
import kotlinx.coroutines.currentCoroutineContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * The one change of a request. Its steps write in the same change, and what they mean for the transactions is worked out after
 * the last of them: halfway, the two amounts of a payment that are corrected together wouldn't add up.
 */
internal class RequestChange : AbstractCoroutineContextElement(Key) {
    /** None until a step has something to write. */
    var id: Long? = null

    /** Something was written since the transactions were last worked out. */
    var waiting = false

    /** How the records were matched when they were last worked out, so that only what changed since is matched again. */
    var baseline: Baseline? = null

    /** The request brings no file or download, so only what it reaches is worked out and written again. */
    var narrow = false

    /** The records that are all the request wrote of what sources said, if it only types. */
    var typedRecords = emptySet<Long>()

    /** What a narrow request rewrites, for its report. */
    var rewritten: RewrittenTransactions? = null

    /** The records that the request decides about. */
    val about = mutableSetOf<Long>()

    /** Of each comparison asked about, the events that its sources show. No decision changes that. */
    val shownEvents = mutableMapOf<Long, Set<Long>>()

    /** Of each comparison asked about, the records that count as ours, which a later decision may change. */
    val countedEvents = mutableMapOf<Long, Set<Long>>()

    fun forgetComparisons() {
        shownEvents.clear()
        countedEvents.clear()
    }

    /** The change that the request undoes, if it is an undo. */
    var undoes: Long? = null

    companion object Key : CoroutineContext.Key<RequestChange>
}

internal suspend fun requestChange(): RequestChange? = currentCoroutineContext()[RequestChange]

/**
 * Works everything out again after what [change] wrote. A step of a request leaves it to the end. The records it is [about] must
 * still be counted afterwards, and not set aside because their sides no longer agree: otherwise nothing is saved.
 */
internal suspend fun LedgerDatabase.settle(
    change: Long,
    about: List<Long> = emptyList(),
) {
    val request = requestChange()
    if (request == null) {
        this.conclude(change, about.toSet())
        this.dropUnalteredVersions(change)
    } else {
        request.about += about
        request.waiting = true
        request.countedEvents.clear()
    }
}

/** For a step that reads the transactions, which the steps before it may have altered. */
internal suspend fun LedgerDatabase.settleWaiting() {
    val request = requestChange()?.takeIf { it.waiting } ?: return
    this.conclude(checkNotNull(request.id), emptySet())
    request.waiting = false
}

/**
 * Ends the change of a request, if it made one. One that altered nothing and added no source, as when a form is saved as it
 * was, is taken out again. Otherwise an undo says which change it undid.
 */
internal suspend fun LedgerDatabase.finishRequest() {
    val request = requestChange() ?: return
    val change = request.id ?: return
    if (request.waiting) this.conclude(change, request.about)
    request.waiting = false
    this.dropUnalteredVersions(change)
    this.write.historyQueries.dropEmptyChange(change)
    if (!this.read.decisionsQueries
            .changeExists(change)
            .awaitAsOne()
    ) {
        return
    }
    request.undoes?.let { this.write.historyQueries.saveUndo(change, it) }
}

/** Only a real difference is kept, once all of the change is written. */
internal suspend fun LedgerDatabase.keepOnlyDifferences(change: Long) {
    if (requestChange() == null) this.dropUnalteredVersions(change)
}

private suspend fun LedgerDatabase.conclude(
    change: Long,
    about: Set<Long>,
) {
    val request = requestChange()
    val worked = this.concludeAll(request?.baseline, request?.narrow == true, request?.typedRecords.orEmpty())
    request?.baseline = baselineOf(worked.records, worked.matched, worked.loaded)
    val disagreeing =
        worked.conclusions.filter { conclusion ->
            conclusion.setAside == SIDES_DISAGREE && conclusion.records.any { it.id in about }
        }
    val differences = disagreeing.flatMap { it.unbalanced }
    require(disagreeing.isEmpty() || differences.isNotEmpty()) { "It would move money from an account to itself" }
    if (disagreeing.isNotEmpty()) throw DoesNotAddUp(differences)
    require(worked.conclusions.none { it.setAside == ITEMISES_NOTHING && it.records.any { record -> record.id in about } }) {
        "What it says the parts of isn't there. Say which payment it is"
    }
    this.replaceConclusions(
        worked.counted,
        change,
        this.matchedRecordSets().filterValues { it !in worked.untouched },
    )
    this.cleanupUnusedAccountPeople(change)
    this.cleanupUnusedAssets()
    this.keepFactHistory(change)
    this.keepSuggestions(worked)
}

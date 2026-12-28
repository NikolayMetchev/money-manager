package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull

/** A decision that lost its target and waits for a person: the change that made it, and the one that lost its target. */
data class UnpairedDecision(
    val decision: Long,
    val made: Long,
    val lost: Long,
    val content: LostDecision,
)

/** Every decision that lost its target and hasn't been withdrawn. */
suspend fun LedgerDatabase.unpairedDecisions(): List<UnpairedDecision> =
    read.decisionsQueries.openUnpairedDecisions().awaitAsList().map {
        UnpairedDecision(it.decision_id, it.made, it.lost, snapshotJson.decodeFromString<LostDecision>(it.content))
    }

suspend fun LedgerDatabase.unpairedDecision(decision: Long): UnpairedDecision? =
    read.decisionsQueries.unpairedDecision(decision).awaitAsOneOrNull()?.let {
        UnpairedDecision(it.decision_id, it.made, it.lost, snapshotJson.decodeFromString<LostDecision>(it.content))
    }

/** What was kept of a lost decision, so that it can be kept again. */
fun lostDecisionOf(content: String): LostDecision = snapshotJson.decodeFromString<LostDecision>(content)

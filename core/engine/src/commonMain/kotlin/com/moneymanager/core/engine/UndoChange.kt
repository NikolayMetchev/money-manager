package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.model.ChangeStamp
import com.moneymanager.core.model.SourceKey

/**
 * The request that takes back a whole [change], itself saved as one change: its decisions still in force are withdrawn, what it
 * added or a person typed in it is removed, what it removed comes back, and what a person took away is typed again. What was
 * changed again since stays as it is now. Refused if there is nothing left to take back, or if it can't be: reading again, a
 * newer version of the app, a withdrawal, which is decided again instead, and what happened to a category itself.
 */
suspend fun MoneyManagerDatabase.undoRequest(
    change: Long,
    at: ChangeStamp,
): ImportRequest =
    this.transactionWithResult {
        require(decisionsQueries.changeExists(change).awaitAsOne()) { "There is no change $change" }
        require(workedOutAgainBy(change) == null) { "A newer version of the app worked this out, which can't be undone" }
        require(!categoriesQueries.changeAltersCategories(change).awaitAsOne()) { "A category is changed back by editing it" }
        // What was forgotten or made again had lost its target. Undoing what was made again brings the question back.
        val withdrawn = decisionsQueries.withdrawnByChange(change).awaitAsList()
        require(
            withdrawn.isEmpty() ||
                (withdrawn.all { it.content != null } && decisionsQueries.decisionsMadeByChange(change).awaitAsOne()),
        ) { "What this took back has to be decided again" }
        require(entitiesQueries.entitiesGoneInChange(change).awaitAsList().isEmpty()) { "What this deleted has to be added again" }
        val touched = queriesQueries.changeSources(change).awaitAsList()
        val latest = touched.filter { ledgerQueries.sourceLastChange(it.source_id).awaitAsOne().change_id == change }
        val [again, others] = latest.partition { it.action == SourceAction.READ_AGAIN.name }
        // A typed record is changed back to what it said before. A file that was read again is not.
        val typed =
            touched.filter { it.action == SourceAction.READ_AGAIN.name }.associate { source ->
                val previous = this@undoRequest.typedContent(source.source_id, change)
                requireNotNull(previous) { "Reading a file again can't be undone" }
                source.source_id to previous
            }
        val request =
            ImportRequest(
                time = at,
                sourceChanges =
                    others.associate { source ->
                        SourceKey(sourceLifecycleQueries.sourceKey(source.source_id).awaitAsOne()) to
                            if (source.action == SourceAction.REMOVED.name) SourceChange.RESTORE else SourceChange.REMOVE
                    },
                typed =
                    again.map { source ->
                        val key = SourceKey(sourceLifecycleQueries.sourceKey(source.source_id).awaitAsOne())
                        typed.getValue(source.source_id).copy(key = key)
                    },
                edits =
                    this@undoRequest.factsTakenAway(change) + this@undoRequest.settingsToRestore(change) +
                        this@undoRequest.entitiesCreated(change),
                decisions =
                    decisionsQueries.decisionsOfChangeInForce(change).awaitAsList().map { RequestDecision.Withdraw(it) } +
                        withdrawn.mapNotNull { row -> row.content?.let(RequestDecision::LoseAgain) },
            )
        require(
            request.sourceChanges.isNotEmpty() || request.typed.isNotEmpty() || request.edits.isNotEmpty() ||
                request.decisions.isNotEmpty(),
        ) {
            "Nothing of it is left to undo"
        }
        request
    }

/** What a person took away from an entity, to be typed again. */
private suspend fun MoneyManagerDatabase.factsTakenAway(change: Long): List<Edit> =
    this.entitiesQueries
        .factsTakenAwayInChange(change)
        .awaitAsList()
        .groupBy { it.entity_id }
        .map { [entity, facts] ->
            val kind = this.kindOf(entity)
            Edit.AddFacts(
                entity,
                facts.mapNotNull { fact ->
                    when (fact.fact) {
                        "NAME" -> {
                            TypedFact.Name(fact.value_)
                        }

                        "OWNER" -> {
                            TypedFact.Owner(fact.value_.toLong())
                        }

                        "THROUGH" -> {
                            TypedFact.Through(fact.value_)
                        }

                        else -> {
                            entitiesQueries.identifierType(kind.name, fact.label).awaitAsOneOrNull()?.let {
                                SavedIdentifier(it.id, fact.value_)
                            }
                        }
                    }
                },
            )
        }

/** The entities it created, unless something has come to need them since. */
private suspend fun MoneyManagerDatabase.entitiesCreated(change: Long): List<Edit> {
    val decided =
        this.decisionsQueries
            .decisionsOfChangeInForce(change)
            .awaitAsList()
            .toSet()
    return this.entitiesQueries
        .entitiesOnlyTypedInChange(change)
        .awaitAsList()
        .filter { entity ->
            // Somebody it made may own an account only by what it typed, which goes with it.
            this.entitiesQueries.entityUses(entity).awaitAsOne() ==
                this.entitiesQueries.ownershipsTypedInChange(entity, change).awaitAsOne() &&
                this.decisionsQueries
                    .decisionsAboutEntity(entity)
                    .awaitAsList()
                    .all { it in decided }
        }.map { Edit.Delete(it) }
}

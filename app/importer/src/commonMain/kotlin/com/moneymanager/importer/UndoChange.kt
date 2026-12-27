package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.CategoryChange
import com.moneymanager.database.CategoryState
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.importengineapi.Edit
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.SavedIdentifier
import com.moneymanager.importengineapi.SourceChange
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.importengineapi.TypedRecord
import kotlinx.serialization.json.Json

/** The request of [planUndo], for a caller that only needs to know that there is one. */
suspend fun LedgerDatabase.undoRequest(
    change: Long,
    at: ChangeStamp,
): ImportRequest =
    when (val plan = planUndo(change, at)) {
        is UndoPlan.Possible -> plan.request
        is UndoPlan.Refused -> throw IllegalArgumentException(plan.reason.message())
    }

private fun UndoRefusal.message(): String =
    when (this) {
        UndoRefusal.READ_AGAIN -> "Reading a file again can't be undone"
        UndoRefusal.NEWER_VERSION -> "A newer version of the app worked this out, which can't be undone"
        UndoRefusal.ERASED -> "Erasing can't be undone"
        UndoRefusal.ERASED_SINCE -> "It has been erased since, so it can't be restored"
        UndoRefusal.DELETED -> "What this deleted has to be added again"
        UndoRefusal.REMOVED_SINCE -> "What this added has been removed since"
        UndoRefusal.NOTHING_LEFT -> "Nothing of it is left to undo"
    }

/**
 * What takes back a whole [change], itself saved as one change: its decisions still in force are withdrawn and those it
 * withdrew are decided again, what it added or a person typed in it is removed, what it removed comes back, what a person
 * took away is typed again, and categories are as before. It reverses only what is still as that change left it, and says
 * what it leaves. There is none if nothing is left, or if it can't be: reading again, a newer version of the app, erasing
 * and deleting.
 */
suspend fun LedgerDatabase.planUndo(
    change: Long,
    at: ChangeStamp,
): UndoPlan =
    this.transactionWithResult {
        require(read.decisionsQueries.changeExists(change).awaitAsOne()) { "There is no change $change" }
        if (workedOutAgainBy(change) != null) return@transactionWithResult UndoPlan.Refused(UndoRefusal.NEWER_VERSION)
        val erased = read.historyQueries.erasedOfChange(change).awaitAsList()
        if (erased.any { it.action == ERASURE }) return@transactionWithResult UndoPlan.Refused(UndoRefusal.ERASED)
        val touched = read.queriesQueries.changeSources(change).awaitAsList()
        // A file or download that is added tidies up accounts that nothing uses any more. Nobody deleted those.
        if (touched.isEmpty() &&
            read.entitiesQueries
                .entitiesGoneInChange(change)
                .awaitAsList()
                .isNotEmpty()
        ) {
            return@transactionWithResult UndoPlan.Refused(UndoRefusal.DELETED)
        }
        // A typed record is changed back to what it said before. A file that was read again is not.
        val typed = mutableMapOf<Long, TypedRecord>()
        for (source in touched.filter { it.action == SourceAction.READ_AGAIN.name }) {
            typed[source.source_id] = this@planUndo.typedContent(source.source_id, change)
                ?: return@transactionWithResult UndoPlan.Refused(UndoRefusal.READ_AGAIN)
        }
        val left = mutableListOf<LeftAlone>()
        val latest = mutableListOf<Pair<Long, String>>()
        for (source in touched) {
            val last =
                requireNotNull(
                    read.ledgerQueries
                        .sourceLastChange(source.source_id)
                        .awaitAsOne()
                        .change_id,
                )
            if (last == change) latest += source.source_id to source.action else left += LeftAlone.Source(source.source_id, last)
        }
        val [again, others] = latest.partition { it.second == SourceAction.READ_AGAIN.name }
        val request =
            ImportRequest(
                time = at,
                sourceChanges =
                    others.associate { [source, action] ->
                        this@planUndo.keyOf(source) to
                            if (action == SourceAction.REMOVED.name) SourceChange.RESTORE else SourceChange.REMOVE
                    },
                typed = again.map { [source, _] -> typed.getValue(source).copy(key = this@planUndo.keyOf(source)) },
                edits =
                    this@planUndo.factsTakenAway(change, left) + this@planUndo.settingsToRestore(change, left) +
                        this@planUndo.entitiesCreated(change, left) + this@planUndo.categoriesToRestore(change, left),
                decisions = this@planUndo.decisionsToRestore(change, left),
                undoes = change,
            )
        val nothing =
            request.sourceChanges.isEmpty() && request.typed.isEmpty() && request.edits.isEmpty() && request.decisions.isEmpty()
        if (!nothing) return@transactionWithResult UndoPlan.Possible(request, left)
        val removedSince =
            left.isNotEmpty() && left.all { it is LeftAlone.Source && read.sourceLifecycleQueries.isSourceRemoved(it.source).awaitAsOne() }
        val reason =
            when {
                touched.isEmpty() && erased.isNotEmpty() -> UndoRefusal.ERASED_SINCE
                removedSince -> UndoRefusal.REMOVED_SINCE
                else -> UndoRefusal.NOTHING_LEFT
            }
        UndoPlan.Refused(reason, left)
    }

private const val ERASURE = "ERASED"

private suspend fun LedgerDatabase.keyOf(source: Long): SourceKey = SourceKey(read.sourceLifecycleQueries.sourceKey(source).awaitAsOne())

private suspend fun LedgerDatabase.decisionsToRestore(
    change: Long,
    left: MutableList<LeftAlone>,
): List<RequestDecision> {
    // What a removal carried over to another record is part of what was decided, and goes or stays with it.
    val copies = read.historyQueries.copiesOfChange(change).awaitAsList()
    val originOf = copies.associate { it.decision_id to it.origin_decision_id }

    fun origin(decision: Long) = originOf[decision] ?: decision

    val replaced =
        read.historyQueries
            .replacedSince(change)
            .awaitAsList()
            .associate { origin(it.decision_id) to requireNotNull(it.since) } +
            read.historyQueries
                .decidedAgainSince(change)
                .awaitAsList()
                .associate { it.decision_id to requireNotNull(it.since) }
    for (gone in read.historyQueries.withdrawnSince(change).awaitAsList()) left += LeftAlone.Decision(gone.decision_id, gone.since)
    val gone = left.filterIsInstance<LeftAlone.Decision>().map { it.decision }.toSet()
    for ([decision, since] in replaced) if (decision !in gone) left += LeftAlone.Decision(decision, since)
    val made =
        (
            read.decisionsQueries.decisionsOfChangeInForce(change).awaitAsList() +
                read.historyQueries.unpairedMadeByChange(change).awaitAsList() +
                copies.filter { it.made }.map { it.decision_id }
        ).distinct().filterNot { origin(it) in replaced }
    val takenBack =
        read.decisionsQueries
            .withdrawnByChange(change)
            .awaitAsList()
            .filterNot { origin(it.decision_id) in replaced }
    return made.map { RequestDecision.Withdraw(it) } +
        takenBack.mapNotNull { row ->
            val content = row.content
            when {
                content != null -> RequestDecision.LoseAgain(content)

                // What an erased source was about is gone.
                read.historyQueries
                    .decisionSettles(row.decision_id)
                    .awaitAsList()
                    .isEmpty() -> null

                else -> RequestDecision.DecideAgain(row.decision_id)
            }
        }
}

/** What a person took away from an entity, to be typed again. */
private suspend fun LedgerDatabase.factsTakenAway(
    change: Long,
    left: MutableList<LeftAlone>,
): List<Edit> {
    val gone =
        this.read.entitiesQueries.factsTakenAwayInChange(change).awaitAsList().filter { fact ->
            val since =
                read.historyQueries
                    .factSaidSince(fact.entity_id, fact.fact, fact.value_, change)
                    .awaitAsOne()
                    .since
            if (since != null) left += LeftAlone.Fact(fact.entity_id, fact.label, fact.value_, since)
            since == null
        }
    return gone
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
                            read.entitiesQueries.identifierType(kind.name, fact.label).awaitAsOneOrNull()?.let {
                                SavedIdentifier(it.id, fact.value_)
                            }
                        }
                    }
                },
            )
        }
}

/** The entities it created, unless something has come to need them since. */
private suspend fun LedgerDatabase.entitiesCreated(
    change: Long,
    left: MutableList<LeftAlone>,
): List<Edit> {
    val decided =
        this.read.decisionsQueries
            .decisionsOfChangeInForce(change)
            .awaitAsList()
            .toSet()
    val unused =
        this.read.entitiesQueries
            .entitiesOnlyTypedInChange(change)
            .awaitAsList()
            .filter { entity ->
                // Somebody it made may own an account only by what it typed, which goes with it.
                this.read.entitiesQueries
                    .entityUses(entity)
                    .awaitAsOne() ==
                    this.read.entitiesQueries
                        .ownershipsTypedInChange(entity, change)
                        .awaitAsOne() &&
                    this.read.decisionsQueries
                        .decisionsAboutEntity(entity)
                        .awaitAsList()
                        .all { it in decided }
            }
    for (entity in read.historyQueries.entitiesTypedIntoBeing(change).awaitAsList()) {
        if (entity !in unused) left += LeftAlone.EntityInUse(entity)
    }
    return unused.map { Edit.Delete(it) }
}

/**
 * The edits that make categories as they were. Those that come back do first, the upper ones before what is below them, so
 * that others can move into them. Those that go do so the newest first, and after the moves out of them.
 */
private suspend fun LedgerDatabase.categoriesToRestore(
    change: Long,
    left: MutableList<LeftAlone>,
): List<Edit> {
    val did =
        read.categoriesQueries
            .categoryVersionsOfChange(change)
            .awaitAsList()
            .asReversed()
            .map { it.category_id to Json.decodeFromString<CategoryChange>(it.content) }
    val restored =
        did
            .filter { [category, version] ->
                version.before?.removed == false && version.after.removed && categoryState(category).isAs(version.after)
            }.sortedBy { [_, version] -> version.before?.path?.size }
            .map { it.first }
    val removing = mutableSetOf<Long>()
    val edits =
        did.flatMap { [category, version] ->
            val movedOut =
                did
                    .filter { [_, other] -> other.after.parent == category && other.before?.parent != category }
                    .map { it.first }
            val edits = categoryToRestore(category, change, version, restored, removing + movedOut, removing, left)
            if (edits.any { it is Edit.RemoveCategory }) removing += category
            edits
        }
    return edits.sortedBy { edit ->
        if (edit is Edit.RestoreCategory) restored.indexOf(edit.category) else restored.size
    }
}

/**
 * What makes [category] as it was before [change], or nothing if it can't or needn't be. [restored] come back before it,
 * [leaving] are no longer below it when it goes, and [removing] go before it.
 */
private suspend fun LedgerDatabase.categoryToRestore(
    category: Long,
    change: Long,
    did: CategoryChange,
    restored: List<Long>,
    leaving: Set<Long>,
    removing: Set<Long>,
    left: MutableList<LeftAlone>,
): List<Edit> {
    val before = did.before
    // One below a renamed or moved one only has another path.
    if (before != null && before.isAs(did.after)) return emptyList()
    if (!categoryState(category).isAs(did.after)) {
        changedSince(category, change)?.let { left += LeftAlone.Category(category, it) }
        return emptyList()
    }
    if (before == null) {
        val needed =
            read.categoriesQueries.categoryInUse(category).awaitAsOne() ||
                read.categoriesQueries
                    .childrenOfCategory(category)
                    .awaitAsList()
                    .any { it.id !in removing }
        if (needed) left += LeftAlone.CategoryInUse(category)
        return if (needed) emptyList() else listOf(Edit.RemoveCategory(category, null))
    }
    if (!did.after.removed && before.removed) {
        // What has been put below it since keeps it.
        val needed =
            read.categoriesQueries
                .childrenOfCategory(category)
                .awaitAsList()
                .any { it.id !in leaving }
        if (needed) left += LeftAlone.CategoryInUse(category)
        return if (needed) emptyList() else listOf(Edit.RemoveCategory(category, null))
    }
    val restore = Edit.RestoreCategory(category).takeIf { did.after.removed && !before.removed }
    if (before.name == did.after.name && before.parent == did.after.parent) return listOfNotNull(restore)
    // It can't move back into one that has been removed since and stays so.
    val parent = before.parent
    if (parent != null && parent !in restored && read.categoriesQueries.categoryById(parent).awaitAsOneOrNull() == null) {
        changedSince(parent, change)?.let { left += LeftAlone.Category(category, it) }
        return listOfNotNull(restore)
    }
    return listOfNotNull(restore, Edit.ChangeCategory(category, before.name, parent))
}

/** The latest change after [change] that renamed, moved, removed or restored the category. */
private suspend fun LedgerDatabase.changedSince(
    category: Long,
    change: Long,
): Long? =
    read.categoriesQueries
        .categoryChangedSince(category, change)
        .awaitAsList()
        .firstOrNull { later ->
            val then = Json.decodeFromString<CategoryChange>(later.content)
            then.before?.isAs(then.after) != true
        }?.change_id

private fun CategoryState.isAs(other: CategoryState): Boolean = name == other.name && parent == other.parent && removed == other.removed

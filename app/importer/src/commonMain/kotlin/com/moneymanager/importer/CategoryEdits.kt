package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.CategoryChange
import com.moneymanager.database.CategoryState
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.preserveTransactionVersion
import com.moneymanager.database.refundsOf
import com.moneymanager.domain.model.ChangeStamp
import kotlinx.serialization.json.Json

suspend fun LedgerDatabase.createCategory(
    name: String,
    parent: Long?,
    at: ChangeStamp,
): Long =
    this.transactionWithResult {
        checkCategoryName(name, parent, null)
        val change = newChange(at)
        write.categoriesQueries.insertCategory(name.trim())
        val category = read.ledgerQueries.lastId().awaitAsOne()
        if (parent != null) write.categoriesQueries.setCategoryParent(category, parent)
        recordCategory(category, change, null)
        write.ledgerQueries.renewMark()
        category
    }

/** Renames or moves a category. False if it is so already. */
suspend fun LedgerDatabase.editCategory(
    category: Long,
    name: String,
    parent: Long?,
    at: ChangeStamp,
): Boolean =
    this.transactionWithResult {
        val reads = read.categoriesQueries
        val writes = write.categoriesQueries
        val old = requireCategory(category)
        if (old.name == name.trim() && reads.categoryParent(category).awaitAsOneOrNull() == parent) return@transactionWithResult false
        checkCategoryName(name, parent, category)
        val change = newChange(at)
        // Those below it are called by another path from now on.
        val before = reads.categoryDescendants(category).awaitAsList().associateWith { categoryState(it) }
        writes.renameCategory(name.trim(), category)
        if (parent == null) writes.clearCategoryParent(category) else writes.setCategoryParent(category, parent)
        for ([descendant, was] in before) recordCategory(descendant, change, was)
        write.ledgerQueries.renewMark()
        true
    }

/**
 * The caller chooses where payments assigned to the removed category go. Those inside it move up to its parent, in the same
 * change.
 */
suspend fun LedgerDatabase.removeCategory(
    category: Long,
    replacement: Long?,
    at: ChangeStamp,
): Long =
    this.transactionWithResult {
        val reads = read.categoriesQueries
        val writes = write.categoriesQueries
        requireCategory(category)
        require(replacement != category) { "A category can't replace itself" }
        replacement?.let { requireCategory(it) }
        val parent = reads.categoryParent(category).awaitAsOneOrNull()
        val children = reads.childrenOfCategory(category).awaitAsList()
        // Also its own name, which it needs again if it is brought back.
        val names = reads.siblingCategories(parent).awaitAsList().map { it.name.lowercase() }
        val clashing = children.map { it.name }.filter { it.lowercase() in names }
        require(clashing.isEmpty()) { "There is already a category called ${clashing.joinToString()} where it would move to" }
        settleWaiting()
        val change = newChange(at)
        // Those below it are called by another path from now on.
        val before = reads.categoryDescendants(category).awaitAsList().associateWith { categoryState(it) }
        for (child in children) {
            if (parent == null) writes.clearCategoryParent(child.id) else writes.setCategoryParent(child.id, parent)
        }
        for (transaction in reads.transactionsExplicitlyCategorised(category).awaitAsList()) {
            decideCategory(transaction, replacement, change)
        }
        writes.markCategoryRemoved(category)
        for ([descendant, was] in before) recordCategory(descendant, change, was)
        keepOnlyDifferences(change)
        write.ledgerQueries.renewMark()
        change
    }

/**
 * Brings a removed category back. Undoing the change that removed it does this too, and gives its payments back to it.
 */
suspend fun LedgerDatabase.restoreCategory(
    category: Long,
    at: ChangeStamp,
) {
    this.transaction {
        val reads = read.categoriesQueries
        val writes = write.categoriesQueries
        require(reads.isCategoryRemoved(category).awaitAsOne()) { "The category wasn't removed" }
        val was = categoryState(category)
        was.parent?.let { requireCategory(it) }
        checkCategoryName(was.name, was.parent, category)
        val change = newChange(at)
        writes.restoreCategory(category)
        recordCategory(category, change, was)
        write.ledgerQueries.renewMark()
    }
}

private suspend fun LedgerDatabase.requireCategory(category: Long) =
    requireNotNull(read.categoriesQueries.categoryById(category).awaitAsOneOrNull()) { "There is no category $category" }

/** A category as it is now, also one that was removed. */
internal suspend fun LedgerDatabase.categoryState(category: Long): CategoryState {
    val queries = read.categoriesQueries
    return CategoryState(
        queries.categoryEvenIfRemoved(category).awaitAsOne().name,
        queries.categoryParent(category).awaitAsOneOrNull(),
        queries
            .categoryAncestors(category)
            .awaitAsList()
            .map { it.name }
            .asReversed(),
        queries.isCategoryRemoved(category).awaitAsOne(),
    )
}

/** Keeps what [change] did to a category: what it was before the change, and what it is after it. */
private suspend fun LedgerDatabase.recordCategory(
    category: Long,
    change: Long,
    was: CategoryState?,
) {
    val reads = read.categoriesQueries
    val writes = write.categoriesQueries
    val kept = reads.categoryVersion(category, change).awaitAsOneOrNull()?.let { Json.decodeFromString<CategoryChange>(it) }
    val before = if (kept == null) was else kept.before
    writes.saveCategoryVersion(category, change, Json.encodeToString(CategoryChange(before, categoryState(category))))
}

private suspend fun LedgerDatabase.checkCategoryName(
    name: String,
    parent: Long?,
    category: Long?,
) {
    require(name.isNotBlank()) { "A category needs a name" }
    val queries = read.categoriesQueries
    if (parent != null) {
        requireCategory(parent)
        require(queries.categoryAncestors(parent).awaitAsList().none { it.id == category }) { "A category cannot be above itself" }
    }
    require(queries.siblingCategories(parent).awaitAsList().none { it.id != category && it.name.equals(name.trim(), ignoreCase = true) }) {
        "There is already a category with that name here"
    }
}

private suspend fun LedgerDatabase.decideCategory(
    transaction: Long,
    category: Long?,
    change: Long,
) {
    val record =
        read.ledgerQueries
            .transactionRecords(transaction)
            .awaitAsList()
            .first()
    this.preserveTransactionVersion(transaction, change)
    // A purchase's categorisation also changes the shown category of its refunds.
    for (refund in refundsOf(transaction)) {
        this.preserveTransactionVersion(refund, change)
    }
    write.decisionsQueries.insertDecision(change)
    val decision = read.ledgerQueries.lastId().awaitAsOne()
    write.decisionsQueries.insertRecordTarget(decision, record.id)
    if (category ==
        null
    ) {
        write.categoriesQueries.categoryNoneDecision(decision)
    } else {
        write.categoriesQueries.categoryDecision(decision, category)
    }
}

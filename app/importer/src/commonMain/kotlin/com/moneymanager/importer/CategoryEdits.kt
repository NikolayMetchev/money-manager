package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.CategoryChange
import com.moneymanager.database.CategoryState
import com.moneymanager.database.preserveTransactionVersion
import com.moneymanager.database.refundsOf
import com.moneymanager.database.sql.MoneyManagerDatabase
import com.moneymanager.domain.model.ChangeStamp
import kotlinx.serialization.json.Json

suspend fun MoneyManagerDatabase.createCategory(
    name: String,
    parent: Long?,
    at: ChangeStamp,
): Long =
    this.transactionWithResult {
        checkCategoryName(name, parent, null)
        val change = newChange(at)
        categoriesQueries.insertCategory(name.trim())
        val category = ledgerQueries.lastId().awaitAsOne()
        if (parent != null) categoriesQueries.setCategoryParent(category, parent)
        recordCategory(category, change, null)
        ledgerQueries.renewMark()
        category
    }

/** Renames or moves a category. False if it is so already. */
suspend fun MoneyManagerDatabase.editCategory(
    category: Long,
    name: String,
    parent: Long?,
    at: ChangeStamp,
): Boolean =
    this.transactionWithResult {
        val queries = categoriesQueries
        val old = requireCategory(category)
        if (old.name == name.trim() && queries.categoryParent(category).awaitAsOneOrNull() == parent) return@transactionWithResult false
        checkCategoryName(name, parent, category)
        val change = newChange(at)
        // Those below it are called by another path from now on.
        val before = queries.categoryDescendants(category).awaitAsList().associateWith { categoryState(it) }
        queries.renameCategory(name.trim(), category)
        if (parent == null) queries.clearCategoryParent(category) else queries.setCategoryParent(category, parent)
        for ([descendant, was] in before) recordCategory(descendant, change, was)
        ledgerQueries.renewMark()
        true
    }

/**
 * The caller chooses where payments assigned to the removed category go. Those inside it move up to its parent, in the same
 * change.
 */
suspend fun MoneyManagerDatabase.removeCategory(
    category: Long,
    replacement: Long?,
    at: ChangeStamp,
): Long =
    this.transactionWithResult {
        val queries = categoriesQueries
        requireCategory(category)
        require(replacement != category) { "A category can't replace itself" }
        replacement?.let { requireCategory(it) }
        val parent = queries.categoryParent(category).awaitAsOneOrNull()
        val children = queries.childrenOfCategory(category).awaitAsList()
        // Also its own name, which it needs again if it is brought back.
        val names = queries.siblingCategories(parent).awaitAsList().map { it.name.lowercase() }
        val clashing = children.map { it.name }.filter { it.lowercase() in names }
        require(clashing.isEmpty()) { "There is already a category called ${clashing.joinToString()} where it would move to" }
        settleWaiting()
        val change = newChange(at)
        // Those below it are called by another path from now on.
        val before = queries.categoryDescendants(category).awaitAsList().associateWith { categoryState(it) }
        for (child in children) {
            if (parent == null) queries.clearCategoryParent(child.id) else queries.setCategoryParent(child.id, parent)
        }
        for (transaction in queries.transactionsExplicitlyCategorised(category).awaitAsList()) {
            decideCategory(transaction, replacement, change)
        }
        queries.markCategoryRemoved(category)
        for ([descendant, was] in before) recordCategory(descendant, change, was)
        keepOnlyDifferences(change)
        ledgerQueries.renewMark()
        change
    }

/**
 * Brings a removed category back. Undoing the change that removed it does this too, and gives its payments back to it.
 */
suspend fun MoneyManagerDatabase.restoreCategory(
    category: Long,
    at: ChangeStamp,
) {
    this.transaction {
        val queries = categoriesQueries
        require(queries.isCategoryRemoved(category).awaitAsOne()) { "The category wasn't removed" }
        val was = categoryState(category)
        was.parent?.let { requireCategory(it) }
        checkCategoryName(was.name, was.parent, category)
        val change = newChange(at)
        queries.restoreCategory(category)
        recordCategory(category, change, was)
        ledgerQueries.renewMark()
    }
}

private suspend fun MoneyManagerDatabase.requireCategory(category: Long) =
    requireNotNull(categoriesQueries.categoryById(category).awaitAsOneOrNull()) { "There is no category $category" }

/** A category as it is now, also one that was removed. */
internal suspend fun MoneyManagerDatabase.categoryState(category: Long): CategoryState {
    val queries = this.categoriesQueries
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
private suspend fun MoneyManagerDatabase.recordCategory(
    category: Long,
    change: Long,
    was: CategoryState?,
) {
    val queries = this.categoriesQueries
    val kept = queries.categoryVersion(category, change).awaitAsOneOrNull()?.let { Json.decodeFromString<CategoryChange>(it) }
    val before = if (kept == null) was else kept.before
    queries.saveCategoryVersion(category, change, Json.encodeToString(CategoryChange(before, categoryState(category))))
}

private suspend fun MoneyManagerDatabase.checkCategoryName(
    name: String,
    parent: Long?,
    category: Long?,
) {
    require(name.isNotBlank()) { "A category needs a name" }
    val queries = this.categoriesQueries
    if (parent != null) {
        requireCategory(parent)
        require(queries.categoryAncestors(parent).awaitAsList().none { it.id == category }) { "A category cannot be above itself" }
    }
    require(queries.siblingCategories(parent).awaitAsList().none { it.id != category && it.name.equals(name.trim(), ignoreCase = true) }) {
        "There is already a category with that name here"
    }
}

private suspend fun MoneyManagerDatabase.decideCategory(
    transaction: Long,
    category: Long?,
    change: Long,
) {
    val record = ledgerQueries.transactionRecords(transaction).awaitAsList().first()
    this.preserveTransactionVersion(transaction, change)
    // A purchase's categorisation also changes the shown category of its refunds.
    for (refund in refundsOf(transaction)) {
        this.preserveTransactionVersion(refund, change)
    }
    decisionsQueries.insertDecision(change)
    val decision = ledgerQueries.lastId().awaitAsOne()
    decisionsQueries.insertRecordTarget(decision, record.id)
    if (category == null) categoriesQueries.categoryNoneDecision(decision) else categoriesQueries.categoryDecision(decision, category)
}

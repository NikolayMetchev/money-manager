package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.core.db.preserveTransactionVersion
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.model.ChangeStamp
import kotlinx.serialization.json.Json

suspend fun MoneyManagerDatabase.createCategory(
    name: String,
    parent: Long?,
    at: ChangeStamp,
): Long =
    this.transactionWithResult {
        checkCategoryName(name, parent, null)
        newChange(at)
        categoriesQueries.insertCategory(name.trim())
        val category = ledgerQueries.lastId().awaitAsOne()
        if (parent != null) categoriesQueries.setCategoryParent(category, parent)
        ledgerQueries.renewMark()
        category
    }

suspend fun MoneyManagerDatabase.editCategory(
    category: Long,
    name: String,
    parent: Long?,
    at: ChangeStamp,
): Boolean =
    this.transactionWithResult {
        val queries = categoriesQueries
        val old = queries.categoryById(category).awaitAsOne()
        if (old.name == name.trim() && queries.categoryParent(category).awaitAsOneOrNull() == parent) return@transactionWithResult false
        checkCategoryName(name, parent, category)
        val change = newChange(at)
        for (descendant in queries.categoryDescendants(category).awaitAsList()) {
            preserveCategory(descendant, change)
        }
        queries.renameCategory(name.trim(), category)
        if (parent == null) queries.clearCategoryParent(category) else queries.setCategoryParent(category, parent)
        ledgerQueries.renewMark()
        true
    }

/** Changes categories as decisions about records. Refunds inherit their purchase unless explicitly categorised. */
suspend fun MoneyManagerDatabase.assignCategories(
    transactions: Set<Long>,
    category: Long?,
    at: ChangeStamp,
) {
    if (transactions.isEmpty()) return
    this.transaction {
        category?.let { categoriesQueries.categoryById(it).awaitAsOne() }
        val change = newChange(at)
        for (transaction in transactions.sorted()) {
            decideCategory(transaction, category, change)
        }
        keepOnlyDifferences(change)
        ledgerQueries.renewMark()
    }
}

/** The caller chooses where payments assigned to the removed category go. */
suspend fun MoneyManagerDatabase.removeCategory(
    category: Long,
    replacement: Long?,
    at: ChangeStamp,
): Long =
    this.transactionWithResult {
        val queries = categoriesQueries
        queries.categoryById(category).awaitAsOne()
        require(replacement != category)
        replacement?.let { queries.categoryById(it).awaitAsOne() }
        require(queries.childrenOfCategory(category).awaitAsList().isEmpty()) { "Move the child categories before removing their parent" }
        val change = newChange(at)
        preserveCategory(category, change)
        for (transaction in queries.transactionsExplicitlyCategorised(category).awaitAsList()) {
            decideCategory(transaction, replacement, change)
        }
        queries.markCategoryRemoved(category)
        keepOnlyDifferences(change)
        ledgerQueries.renewMark()
        change
    }

private suspend fun MoneyManagerDatabase.checkCategoryName(
    name: String,
    parent: Long?,
    category: Long?,
) {
    require(name.isNotBlank())
    val queries = this.categoriesQueries
    if (parent != null) {
        queries.categoryById(parent).awaitAsOne()
        require(queries.categoryAncestors(parent).awaitAsList().none { it.id == category }) { "A category cannot be above itself" }
    }
    require(queries.siblingCategories(parent).awaitAsList().none { it.id != category && it.name.equals(name.trim(), ignoreCase = true) }) {
        "There is already a category with that name here"
    }
}

private suspend fun MoneyManagerDatabase.preserveCategory(
    category: Long,
    change: Long,
) {
    val names =
        this.categoriesQueries
            .categoryAncestors(category)
            .awaitAsList()
            .map { it.name }
            .asReversed()
    val content = Json.encodeToString(names)
    categoriesQueries.saveCategoryVersion(category, change, content)
}

private suspend fun MoneyManagerDatabase.decideCategory(
    transaction: Long,
    category: Long?,
    change: Long,
) {
    val record = ledgerQueries.transactionRecords(transaction).awaitAsList().first()
    this.preserveTransactionVersion(transaction, change)
    // A purchase's categorisation also changes the shown category of its refunds.
    for (refund in categoriesQueries.refundTransactions(transaction).awaitAsList()) {
        this.preserveTransactionVersion(refund, change)
    }
    decisionsQueries.insertDecision(change)
    val decision = ledgerQueries.lastId().awaitAsOne()
    decisionsQueries.insertRecordTarget(decision, record.id)
    if (category == null) categoriesQueries.categoryNoneDecision(decision) else categoriesQueries.categoryDecision(decision, category)
}

/** Undo the decisions made when a category was removed, preserving decisions made later. */
suspend fun MoneyManagerDatabase.undoCategoryRemoval(
    category: Long,
    at: ChangeStamp,
) {
    this.transaction {
        val queries = categoriesQueries
        val removed = queries.removedCategory(category).awaitAsOne()
        val removalChange = requireNotNull(queries.categoryRemovalChange(category).awaitAsOne().MAX)
        checkCategoryName(removed.name, queries.categoryParent(category).awaitAsOneOrNull(), category)
        val change = newChange(at)
        for (transaction in queries.categoryTransactionsInChange(removalChange).awaitAsList()) {
            this@undoCategoryRemoval.preserveTransactionVersion(transaction, change)
            for (refund in queries.refundTransactions(transaction).awaitAsList()) {
                this@undoCategoryRemoval.preserveTransactionVersion(refund, change)
            }
        }
        preserveCategory(category, change)
        queries.restoreCategory(category)
        for (decision in queries.categoryDecisionsInChange(removalChange).awaitAsList()) {
            decisionsQueries.withdrawDecision(decision, change)
        }
        keepOnlyDifferences(change)
        ledgerQueries.renewMark()
    }
}

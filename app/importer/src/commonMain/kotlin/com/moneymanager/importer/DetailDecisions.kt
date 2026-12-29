package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.writer.write
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.importengineapi.CategoryChoice

// What a person says about records that only changes how they are shown. None of it changes a match, so nothing is matched.

/** Gives each of [records] a detail, in the place of what the sources say of it. */
suspend fun LedgerDatabase.setAttribute(
    records: Collection<Long>,
    name: String,
    value: String,
    at: ChangeStamp,
) {
    require(value.isNotBlank()) { "A detail needs a value" }
    decideEach(records, name, at) { decision, attribute ->
        write.attributesQueries.setAttributeDecision(decision, attribute, value.trim())
    }
}

/** Says that each of [records] has no detail of this name, whatever its source says. */
suspend fun LedgerDatabase.removeAttribute(
    records: Collection<Long>,
    name: String,
    at: ChangeStamp,
) {
    decideEach(records, name, at) { decision, attribute -> write.attributesQueries.removeAttributeDecision(decision, attribute) }
}

private suspend fun LedgerDatabase.decideEach(
    records: Collection<Long>,
    name: String,
    at: ChangeStamp,
    save: suspend (decision: Long, attribute: Long) -> Unit,
) {
    require(name.isNotBlank()) { "A detail needs a name" }
    if (records.isEmpty()) return
    decideShown(at, records) { change ->
        write.attributesQueries.insertAttributeName(name.trim())
        val attribute = read.attributesQueries.attributeNameId(name.trim()).awaitAsOne()
        for (record in records) save(newDecision(change, record), attribute)
    }
}

/**
 * Gives each of [records] the category, or none at all. A refund takes the category of its purchase, unless it was given
 * one of its own.
 */
suspend fun LedgerDatabase.categorise(
    records: Collection<Long>,
    category: Long?,
    at: ChangeStamp,
) = categoriseAs(records, category?.let(CategoryChoice::Existing), at)

/** As [categorise], where the category may be one that is typed and made with the same change. */
internal suspend fun LedgerDatabase.categoriseAs(
    records: Collection<Long>,
    choice: CategoryChoice?,
    at: ChangeStamp,
) {
    if (records.isEmpty()) return
    decideShown(at, records) { change ->
        val category = choice?.let { categoryOf(it, at) }
        for (record in records) {
            val decision = newDecision(change, record)
            if (category == null) {
                write.categoriesQueries.categoryNoneDecision(decision)
            } else {
                write.categoriesQueries.categoryDecision(decision, category)
            }
        }
    }
}

/** The category of [choice], made first if it is named and isn't there. */
private suspend fun LedgerDatabase.categoryOf(
    choice: CategoryChoice,
    at: ChangeStamp,
): Long =
    when (choice) {
        is CategoryChoice.Existing -> {
            choice.category.also {
                requireNotNull(read.categoriesQueries.categoryById(it).awaitAsOneOrNull()) { "There is no category $it" }
            }
        }

        is CategoryChoice.Named -> {
            read.categoriesQueries
                .siblingCategories(choice.parent)
                .awaitAsList()
                .firstOrNull { it.name.equals(choice.name.trim(), ignoreCase = true) }
                ?.id
                ?: createCategory(choice.name, choice.parent, at)
        }
    }

/** Like [decide], for decisions that no match reads. */
internal suspend fun <T> LedgerDatabase.decideShown(
    at: ChangeStamp,
    about: Collection<Long>,
    write: suspend (Long) -> T,
): T =
    this.transactionWithResult {
        val change = newChange(at)
        preserveShown(about.toList(), change)
        val result = write(change)
        keepOnlyDifferences(change)
        result
    }

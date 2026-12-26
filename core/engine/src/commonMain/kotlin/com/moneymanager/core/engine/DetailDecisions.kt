package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.model.ChangeStamp

// What a person says about records that only changes how they are shown. None of it changes a match, so nothing is matched.

/** Gives each of [records] a detail, in the place of what the sources say of it. */
suspend fun MoneyManagerDatabase.setAttribute(
    records: Collection<Long>,
    name: String,
    value: String,
    at: ChangeStamp,
) {
    require(value.isNotBlank()) { "A detail needs a value" }
    decideEach(records, name, at) { decision, attribute ->
        attributesQueries.setAttributeDecision(decision, attribute, value.trim())
    }
}

/** Says that each of [records] has no detail of this name, whatever its source says. */
suspend fun MoneyManagerDatabase.removeAttribute(
    records: Collection<Long>,
    name: String,
    at: ChangeStamp,
) {
    decideEach(records, name, at) { decision, attribute -> attributesQueries.removeAttributeDecision(decision, attribute) }
}

private suspend fun MoneyManagerDatabase.decideEach(
    records: Collection<Long>,
    name: String,
    at: ChangeStamp,
    write: suspend (decision: Long, attribute: Long) -> Unit,
) {
    require(name.isNotBlank()) { "A detail needs a name" }
    if (records.isEmpty()) return
    decideShown(at, records) { change ->
        attributesQueries.insertAttributeName(name.trim())
        val attribute = attributesQueries.attributeNameId(name.trim()).awaitAsOne()
        for (record in records) write(newDecision(change, record), attribute)
    }
}

/**
 * Gives each of [records] the category, or none at all. A refund takes the category of its purchase, unless it was given
 * one of its own.
 */
suspend fun MoneyManagerDatabase.categorise(
    records: Collection<Long>,
    category: Long?,
    at: ChangeStamp,
) {
    if (records.isEmpty()) return
    decideShown(at, records) { change ->
        category?.let {
            requireNotNull(categoriesQueries.categoryById(it).awaitAsOneOrNull()) { "There is no category $it" }
        }
        for (record in records) {
            val decision = newDecision(change, record)
            if (category ==
                null
            ) {
                categoriesQueries.categoryNoneDecision(decision)
            } else {
                categoriesQueries.categoryDecision(decision, category)
            }
        }
    }
}

/** Like [decide], for decisions that no match reads. */
internal suspend fun <T> MoneyManagerDatabase.decideShown(
    at: ChangeStamp,
    about: Collection<Long>,
    write: suspend (Long) -> T,
): T =
    this.transactionWithResult {
        val change = newChange(at)
        preserveShown(about.toList(), change)
        val result = write(change)
        shown(change)
        result
    }

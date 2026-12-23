package com.moneymanager.pages.setup

import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.engine.Edit
import com.moneymanager.core.model.ChangeStamp
import com.moneymanager.core.queries.SetupQueries
import com.moneymanager.pages.accounts.Saving
import com.moneymanager.pages.parts.Outcome

/** The tree of categories and what can be done with one. */
class CategoryPages internal constructor(
    database: MoneyManagerDatabase,
    stamp: () -> ChangeStamp,
) : Requests(Saving(database), stamp) {
    private val queries = SetupQueries(database)

    suspend fun tree(): CategoryTree = categoryTree(queries.categories())

    suspend fun add(
        name: String,
        parent: Long?,
    ): Outcome = save(Edit.CreateCategory(name.trim(), parent))

    suspend fun change(
        category: Long,
        name: String,
        parent: Long?,
    ): Outcome = save(Edit.ChangeCategory(category, name.trim(), parent))

    /** The payments given the category are given [replacement], or none. */
    suspend fun remove(
        category: Long,
        replacement: Long?,
    ): Outcome = save(Edit.RemoveCategory(category, replacement))
}

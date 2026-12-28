package com.moneymanager.presenter.setup

import com.moneymanager.database.Ledger
import com.moneymanager.database.repository.repositories
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.importengineapi.Edit
import com.moneymanager.presenter.accounts.Saving
import com.moneymanager.presenter.parts.Outcome

/** The tree of categories and what can be done with one. */
class CategoryPages internal constructor(
    ledger: Ledger,
    stamp: () -> ChangeStamp,
) : Requests(Saving(ledger), stamp) {
    private val categoriesRead = ledger.database.repositories.categories

    suspend fun tree(): CategoryTree = categoryTree(categoriesRead.categories())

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

package com.moneymanager.domain.repository

import com.moneymanager.domain.model.setup.CategoryEntry
import com.moneymanager.domain.model.setup.CategoryNode

/** What payments are sorted into. */
interface CategoryReadRepository {
    /** The tree of categories, in the order of their names. */
    suspend fun nodes(): List<CategoryNode>

    /** [nodes], each with how many payments it and those inside it were given to. */
    suspend fun categories(): List<CategoryEntry>
}

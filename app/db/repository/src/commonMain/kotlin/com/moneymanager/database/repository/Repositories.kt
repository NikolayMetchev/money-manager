package com.moneymanager.database.repository

import com.moneymanager.database.LedgerDatabase
import com.moneymanager.domain.repository.AccountReadRepository
import com.moneymanager.domain.repository.AssetReadRepository
import com.moneymanager.domain.repository.CategoryReadRepository
import com.moneymanager.domain.repository.PersonReadRepository

/** The repositories over one database. */
class Repositories(
    database: LedgerDatabase,
) {
    val accounts: AccountReadRepository = AccountReadRepositoryImpl(database)
    val assets: AssetReadRepository = AssetReadRepositoryImpl(database, accounts)
    val people: PersonReadRepository = PersonReadRepositoryImpl(database, accounts, assets)
    val categories: CategoryReadRepository = CategoryReadRepositoryImpl(database)
}

val LedgerDatabase.repositories: Repositories
    get() = Repositories(this)

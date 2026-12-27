package com.moneymanager.database.di

import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.repository.AccountReadRepositoryImpl
import com.moneymanager.domain.repository.AccountReadRepository

/** The repositories over one database. */
class Repositories(
    database: LedgerDatabase,
) {
    val accounts: AccountReadRepository = AccountReadRepositoryImpl(database)
}

val LedgerDatabase.repositories: Repositories
    get() = Repositories(this)

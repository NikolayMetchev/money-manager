package com.moneymanager.database.di

import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.repository.AccountReadRepositoryImpl
import com.moneymanager.database.repository.AssetReadRepositoryImpl
import com.moneymanager.database.repository.CategoryReadRepositoryImpl
import com.moneymanager.database.repository.PersonReadRepositoryImpl
import com.moneymanager.di.scope.DatabaseScope
import com.moneymanager.domain.repository.AccountReadRepository
import com.moneymanager.domain.repository.AssetReadRepository
import com.moneymanager.domain.repository.CategoryReadRepository
import com.moneymanager.domain.repository.PersonReadRepository
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

/** The repositories over one database. */
@ContributesTo(DatabaseScope::class)
@BindingContainer
object RepositoryModule {
    @Provides
    @SingleIn(DatabaseScope::class)
    fun accounts(database: LedgerDatabase): AccountReadRepository = AccountReadRepositoryImpl(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun assets(
        database: LedgerDatabase,
        accounts: AccountReadRepository,
    ): AssetReadRepository = AssetReadRepositoryImpl(database, accounts)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun people(
        database: LedgerDatabase,
        accounts: AccountReadRepository,
        assets: AssetReadRepository,
    ): PersonReadRepository = PersonReadRepositoryImpl(database, accounts, assets)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun categories(database: LedgerDatabase): CategoryReadRepository = CategoryReadRepositoryImpl(database)
}

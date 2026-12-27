package com.moneymanager.presenter.search.di

import com.moneymanager.database.LedgerDatabase
import com.moneymanager.di.params.DatabaseParams
import com.moneymanager.di.scope.DatabaseScope
import com.moneymanager.presenter.accounts.AccountsPages
import com.moneymanager.presenter.search.SearchPages
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

/** The search pages of one database. */
@ContributesTo(DatabaseScope::class)
@BindingContainer
object SearchModule {
    @Provides
    @SingleIn(DatabaseScope::class)
    fun searchPages(
        params: DatabaseParams,
        database: LedgerDatabase,
        accounts: AccountsPages,
    ): SearchPages = SearchPages(database, accounts, params.dispatcher)
}

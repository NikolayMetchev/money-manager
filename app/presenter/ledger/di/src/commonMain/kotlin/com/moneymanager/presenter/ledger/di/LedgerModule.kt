package com.moneymanager.presenter.ledger.di

import com.moneymanager.database.LedgerDatabase
import com.moneymanager.di.scope.DatabaseScope
import com.moneymanager.presenter.ledger.LedgerPages
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

/** The ledger pages of one database. */
@ContributesTo(DatabaseScope::class)
@BindingContainer
object LedgerModule {
    @Provides
    @SingleIn(DatabaseScope::class)
    fun ledgerPages(database: LedgerDatabase): LedgerPages = LedgerPages(database)
}

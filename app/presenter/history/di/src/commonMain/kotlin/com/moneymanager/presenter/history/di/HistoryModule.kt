package com.moneymanager.presenter.history.di

import com.moneymanager.database.Ledger
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.di.scope.DatabaseScope
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.presenter.history.ChangePages
import com.moneymanager.presenter.history.HistoryPages
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

/** The history pages of one database. */
@ContributesTo(DatabaseScope::class)
@BindingContainer
object HistoryModule {
    @Provides
    @SingleIn(DatabaseScope::class)
    fun historyPages(database: LedgerDatabase): HistoryPages = HistoryPages(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun changePages(
        ledger: Ledger,
        stamp: () -> ChangeStamp,
    ): ChangePages = ChangePages(ledger, stamp)
}

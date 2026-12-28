package com.moneymanager.presenter.spending.di

import com.moneymanager.database.LedgerDatabase
import com.moneymanager.di.params.DatabaseParams
import com.moneymanager.di.scope.DatabaseScope
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.presenter.spending.SpendingPages
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.datetime.LocalDate

/** The spending pages of one database. */
@ContributesTo(DatabaseScope::class)
@BindingContainer
object SpendingModule {
    @Provides
    @SingleIn(DatabaseScope::class)
    fun spendingPages(
        params: DatabaseParams,
        database: LedgerDatabase,
        today: () -> LocalDate,
        stamp: () -> ChangeStamp,
    ): SpendingPages = SpendingPages(database, today, stamp, params.saves, params.dispatcher)
}

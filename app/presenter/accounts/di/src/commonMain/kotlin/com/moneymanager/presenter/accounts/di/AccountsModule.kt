package com.moneymanager.presenter.accounts.di

import com.moneymanager.database.Ledger
import com.moneymanager.di.params.AppParams
import com.moneymanager.di.scope.DatabaseScope
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.presenter.accounts.AccountsPages
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.datetime.LocalDate

/** The accounts pages of one database. */
@ContributesTo(DatabaseScope::class)
@BindingContainer
object AccountsModule {
    @Provides
    @SingleIn(DatabaseScope::class)
    fun accountsPages(
        app: AppParams,
        ledger: Ledger,
        today: () -> LocalDate,
        stamp: () -> ChangeStamp,
    ): AccountsPages = AccountsPages(ledger, today, stamp, app.zone)
}

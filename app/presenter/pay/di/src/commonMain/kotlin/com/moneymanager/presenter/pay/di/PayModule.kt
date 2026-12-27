package com.moneymanager.presenter.pay.di

import com.moneymanager.database.Ledger
import com.moneymanager.di.scope.DatabaseScope
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.presenter.pay.PayPages
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.datetime.LocalDate

/** The pay pages of one database. */
@ContributesTo(DatabaseScope::class)
@BindingContainer
object PayModule {
    @Provides
    @SingleIn(DatabaseScope::class)
    fun payPages(
        ledger: Ledger,
        today: () -> LocalDate,
        stamp: () -> ChangeStamp,
    ): PayPages = PayPages(ledger, today, stamp)
}

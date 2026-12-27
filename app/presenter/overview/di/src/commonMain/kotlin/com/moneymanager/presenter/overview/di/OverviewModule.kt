package com.moneymanager.presenter.overview.di

import com.moneymanager.database.Ledger
import com.moneymanager.di.scope.DatabaseScope
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.presenter.overview.OverviewPages
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.datetime.LocalDate

/** The overview pages of one database. */
@ContributesTo(DatabaseScope::class)
@BindingContainer
object OverviewModule {
    @Provides
    @SingleIn(DatabaseScope::class)
    fun overviewPages(
        ledger: Ledger,
        today: () -> LocalDate,
        stamp: () -> ChangeStamp,
    ): OverviewPages = OverviewPages(ledger, today, stamp)
}

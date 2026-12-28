package com.moneymanager.presenter.why.di

import com.moneymanager.database.Ledger
import com.moneymanager.di.scope.DatabaseScope
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.presenter.why.WhyPages
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

/** The why pages of one database. */
@ContributesTo(DatabaseScope::class)
@BindingContainer
object WhyModule {
    @Provides
    @SingleIn(DatabaseScope::class)
    fun whyPages(
        ledger: Ledger,
        stamp: () -> ChangeStamp,
    ): WhyPages = WhyPages(ledger, stamp)
}

package com.moneymanager.presenter.transactions.di

import com.moneymanager.database.Ledger
import com.moneymanager.di.params.AppParams
import com.moneymanager.di.params.DatabaseParams
import com.moneymanager.di.scope.DatabaseScope
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.presenter.transactions.TransactionList
import com.moneymanager.presenter.transactions.TransactionPages
import com.moneymanager.query.TransactionQueries
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

/** The transactions pages of one database. */
@ContributesTo(DatabaseScope::class)
@BindingContainer
object TransactionsModule {
    @Provides
    @SingleIn(DatabaseScope::class)
    fun transactionPages(
        params: DatabaseParams,
        app: AppParams,
        ledger: Ledger,
        stamp: () -> ChangeStamp,
    ): TransactionPages = TransactionPages(ledger, stamp, params.saves, app.zone, params.dispatcher)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun transactionList(
        params: DatabaseParams,
        queries: TransactionQueries,
    ): TransactionList = TransactionList(queries, params.dispatcher)
}

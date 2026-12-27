package com.moneymanager.query.di

import com.moneymanager.database.LedgerDatabase
import com.moneymanager.di.scope.DatabaseScope
import com.moneymanager.query.ChangeQueries
import com.moneymanager.query.CheckQueries
import com.moneymanager.query.DetailQueries
import com.moneymanager.query.SetupQueries
import com.moneymanager.query.StatusQueries
import com.moneymanager.query.ToDoQueries
import com.moneymanager.query.TransactionQueries
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

/** The reads of one database. */
@ContributesTo(DatabaseScope::class)
@BindingContainer
object QueryModule {
    @Provides
    @SingleIn(DatabaseScope::class)
    fun changeQueries(database: LedgerDatabase): ChangeQueries = ChangeQueries(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun checkQueries(database: LedgerDatabase): CheckQueries = CheckQueries(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun detailQueries(database: LedgerDatabase): DetailQueries = DetailQueries(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun setupQueries(database: LedgerDatabase): SetupQueries = SetupQueries(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun statusQueries(database: LedgerDatabase): StatusQueries = StatusQueries(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun toDoQueries(database: LedgerDatabase): ToDoQueries = ToDoQueries(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun transactionQueries(database: LedgerDatabase): TransactionQueries = TransactionQueries(database)
}

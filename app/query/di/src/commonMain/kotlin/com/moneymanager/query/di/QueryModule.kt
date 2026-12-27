package com.moneymanager.query.di

import com.moneymanager.database.LedgerDatabase
import com.moneymanager.di.scope.DatabaseScope
import com.moneymanager.query.ChangeQueries
import com.moneymanager.query.CheckQueries
import com.moneymanager.query.DetailQueries
import com.moneymanager.query.HistoryQueries
import com.moneymanager.query.LikelyQueries
import com.moneymanager.query.OrderQueries
import com.moneymanager.query.PayQueries
import com.moneymanager.query.PdfQueries
import com.moneymanager.query.SetupQueries
import com.moneymanager.query.SourceQueries
import com.moneymanager.query.SpendingQueries
import com.moneymanager.query.StatusQueries
import com.moneymanager.query.ToDoQueries
import com.moneymanager.query.TransactionQueries
import com.moneymanager.query.WhyQueries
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
    fun historyQueries(database: LedgerDatabase): HistoryQueries = HistoryQueries(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun likelyQueries(database: LedgerDatabase): LikelyQueries = LikelyQueries(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun orderQueries(database: LedgerDatabase): OrderQueries = OrderQueries(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun payQueries(database: LedgerDatabase): PayQueries = PayQueries(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun pdfQueries(database: LedgerDatabase): PdfQueries = PdfQueries(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun setupQueries(database: LedgerDatabase): SetupQueries = SetupQueries(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun sourceQueries(database: LedgerDatabase): SourceQueries = SourceQueries(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun spendingQueries(database: LedgerDatabase): SpendingQueries = SpendingQueries(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun statusQueries(database: LedgerDatabase): StatusQueries = StatusQueries(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun toDoQueries(database: LedgerDatabase): ToDoQueries = ToDoQueries(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun transactionQueries(database: LedgerDatabase): TransactionQueries = TransactionQueries(database)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun whyQueries(database: LedgerDatabase): WhyQueries = WhyQueries(database)
}

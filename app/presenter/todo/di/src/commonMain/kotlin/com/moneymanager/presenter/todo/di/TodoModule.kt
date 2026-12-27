package com.moneymanager.presenter.todo.di

import com.moneymanager.database.Ledger
import com.moneymanager.di.params.DatabaseParams
import com.moneymanager.di.scope.DatabaseScope
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.presenter.todo.ToDoPages
import com.moneymanager.presenter.todo.ToDoSaves
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.datetime.LocalDate

/** The todo pages of one database. */
@ContributesTo(DatabaseScope::class)
@BindingContainer
object TodoModule {
    @Provides
    @SingleIn(DatabaseScope::class)
    fun toDoPages(
        ledger: Ledger,
        today: () -> LocalDate,
        stamp: () -> ChangeStamp,
    ): ToDoPages = ToDoPages(ledger, today, stamp)

    @Provides
    @SingleIn(DatabaseScope::class)
    fun toDoSaves(
        params: DatabaseParams,
        pages: ToDoPages,
    ): ToDoSaves = ToDoSaves(pages, params.saves)
}

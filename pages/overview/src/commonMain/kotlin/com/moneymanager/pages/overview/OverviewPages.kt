package com.moneymanager.pages.overview

import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.model.ChangeStamp
import com.moneymanager.core.queries.TransactionQueries
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.pages.accounts.AccountsPages
import com.moneymanager.pages.checks.ChecksPages
import com.moneymanager.pages.parts.Figure
import com.moneymanager.pages.parts.dateText
import com.moneymanager.pages.spending.RecentMonths
import com.moneymanager.pages.spending.recentMonths
import com.moneymanager.pages.todo.QuestionPageRef
import com.moneymanager.pages.todo.ToDoPages
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate

/** How many questions the overview names. */
private const val QUESTIONS = 3

/** How many assets of what a person has are named. The rest are counted. */
private const val ASSETS = 3

data class WaitingQuestion(
    val ref: QuestionPageRef,
    val title: String,
)

/** What waits for a person: what To do has, and what doesn't agree. */
data class Waiting(
    val number: Int,
    val questions: List<WaitingQuestion>,
    /** How many statement balances don't agree. */
    val differing: Int,
) {
    val nothing: Boolean get() = number == 0 && differing == 0
}

/** Our own accounts together, asset by asset. */
data class Have(
    val totals: List<Figure>,
    /** How many assets besides. */
    val more: Int,
    /** Nothing has been added yet. */
    val nothingAdded: Boolean,
)

/**
 * The overview (docs/v2/design/ui/wizard.md). Each part is a short form of another place, and is read on its own, so that
 * one that takes long doesn't hold the others back.
 */
class OverviewPages(
    private val database: MoneyManagerDatabase,
    private val today: () -> LocalDate,
    stamp: () -> ChangeStamp,
) {
    private val accounts = AccountsPages(database, today, stamp)
    private val toDo = ToDoPages(database, today, stamp)
    private val checks = ChecksPages(database, stamp)
    private val transactions = TransactionQueries(database)

    suspend fun waiting(people: Set<Long>): Waiting =
        withContext(ioDispatcher) {
            val list = toDo.list(people)
            val questions =
                list.groups
                    .flatMap { it.lines }
                    .take(QUESTIONS)
                    .map { WaitingQuestion(it.ref, it.title) }
            Waiting(
                list.number,
                questions,
                checks
                    .balances(people)
                    .part.differing.size,
            )
        }

    suspend fun have(people: Set<Long>): Have =
        withContext(ioDispatcher) {
            val list = accounts.list(people)
            Have(
                list.together.take(ASSETS).map { it.amount },
                maxOf(list.together.size - ASSETS, 0),
                nothingAdded = list.isEmpty,
            )
        }

    /** The date of the newest payment, such as `30 June 2026`, or null without one. */
    suspend fun newestPayment(): String? =
        withContext(ioDispatcher) {
            transactions
                .page(limit = 1)
                .rows
                .firstOrNull()
                ?.let { dateText(LocalDate.parse(it.date)) }
        }

    suspend fun spent(people: Set<Long>): RecentMonths? = recentMonths(database, today(), people)
}

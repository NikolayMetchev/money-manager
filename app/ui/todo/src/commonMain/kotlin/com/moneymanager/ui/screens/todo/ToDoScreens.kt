package com.moneymanager.ui.screens.todo

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.moneymanager.presenter.core.AccountQuestionsRef
import com.moneymanager.presenter.core.NotCountedRef
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.imports.RunState
import com.moneymanager.presenter.imports.Runs
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.todo.QuestionPageRef
import com.moneymanager.presenter.todo.ToDoPages
import com.moneymanager.presenter.todo.ToDoSaves
import com.moneymanager.ui.foundation.PageRead
import com.moneymanager.ui.foundation.PaneContent
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.Screens
import com.moneymanager.ui.screens.why.PageExtras
import com.moneymanager.ui.screens.why.TransactionExtras

/** The To do place: the list of questions and the page of each. */
class ToDoScreens(
    private val pages: ToDoPages,
    private val saves: ToDoSaves,
    /** Reads and downloads what a question asks about. Without it those are answered in Sources. */
    private val runs: Runs? = null,
) : Screens {
    override fun list(place: Place): PaneContent? =
        if (place == Place.TO_DO) ({ ToDoListPane(pages, saves, account = null, runs = runs) }) else null

    override fun page(ref: PageRef): PaneContent? =
        when (ref) {
            is AccountQuestionsRef -> ({ ToDoListPane(pages, saves, ref.account) })
            is QuestionPageRef -> ({ QuestionPane(pages, saves, ref, runs) })
            is NotCountedRef -> ({ NotCountedPane(pages, saves, ref, runs) })
            else -> null
        }

    override suspend fun counts(people: Set<Long>): Map<Place, Int> = mapOf(Place.TO_DO to pages.number(people))

    @Composable
    override fun pendingCount(place: Place): Int {
        if (place != Place.TO_DO || runs == null) return 0
        val reviews by runs.reviews.entries.collectAsState()
        val latest by runs.state.collectAsState()
        val sourceReport = (latest as? RunState.Shown)?.view?.confirm
        return reviews.count { !it.value.applied } + if (sourceReport == null) 0 else 1
    }

    /** [other] with the question of a transaction added to its page, as it is shown where it belongs. */
    fun extras(other: TransactionExtras): TransactionExtras =
        object : TransactionExtras {
            @Composable
            override fun PaneScope.extrasOf(transaction: Long): PageExtras {
                val extras = other.run { extrasOf(transaction) }
                val result by readCached("todo.aboutTransaction", pages, transaction) { pages.aboutTransaction(transaction) }
                val question = (result as? PageRead.Ready)?.value ?: return extras
                return PageExtras(extras.actions + PageAction("See in To do") { open(question) }, extras.details)
            }
        }
}

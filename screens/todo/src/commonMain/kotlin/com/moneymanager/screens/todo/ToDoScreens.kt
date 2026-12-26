package com.moneymanager.screens.todo

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import com.moneymanager.pages.frame.AccountQuestionsRef
import com.moneymanager.pages.frame.NotCountedRef
import com.moneymanager.pages.frame.PageRef
import com.moneymanager.pages.frame.Place
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.sources.Runs
import com.moneymanager.pages.todo.QuestionPageRef
import com.moneymanager.pages.todo.ToDoPages
import com.moneymanager.pages.todo.ToDoSaves
import com.moneymanager.screens.frame.PageRead
import com.moneymanager.screens.frame.PaneContent
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.frame.Screens
import com.moneymanager.screens.why.PageExtras
import com.moneymanager.screens.why.TransactionExtras

/** The To do place: the list of questions and the page of each. */
class ToDoScreens(
    private val pages: ToDoPages,
    private val saves: ToDoSaves,
    /** Reads and downloads what a question asks about. Without it those are answered in Sources. */
    private val runs: Runs? = null,
) : Screens {
    override fun list(place: Place): PaneContent? = if (place == Place.TO_DO) ({ ToDoListPane(pages, saves, account = null) }) else null

    override fun page(ref: PageRef): PaneContent? =
        when (ref) {
            is AccountQuestionsRef -> ({ ToDoListPane(pages, saves, ref.account) })
            is QuestionPageRef -> ({ QuestionPane(pages, saves, ref, runs) })
            is NotCountedRef -> ({ NotCountedPane(pages, saves, ref, runs) })
            else -> null
        }

    override suspend fun counts(people: Set<Long>): Map<Place, Int> = mapOf(Place.TO_DO to pages.number(people))

    /** [other] with the question of a transaction added to its page, as it is shown where it belongs. */
    fun extras(other: TransactionExtras): TransactionExtras =
        object : TransactionExtras {
            @Composable
            override fun PaneScope.extrasOf(transaction: Long): PageExtras {
                val extras = other.run { extrasOf(transaction) }
                val result by read(pages, transaction) { pages.aboutTransaction(transaction) }
                val question = (result as? PageRead.Ready)?.value ?: return extras
                return PageExtras(extras.actions + PageAction("See in To do") { open(question) }, extras.details)
            }
        }
}

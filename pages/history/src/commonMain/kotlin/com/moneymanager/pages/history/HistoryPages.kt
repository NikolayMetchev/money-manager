package com.moneymanager.pages.history

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.queries.AccountKey
import com.moneymanager.core.queries.AccountQueries
import com.moneymanager.core.queries.ChangeFacts
import com.moneymanager.core.queries.ChangeFilter
import com.moneymanager.core.queries.ChangeQueries
import com.moneymanager.core.queries.SetupQueries
import com.moneymanager.core.queries.SourceQueries
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

/** The list of History: what was done, newest first. */
class HistoryPages(
    private val database: MoneyManagerDatabase,
) {
    private val queries = ChangeQueries(database)

    /**
     * The newest [older] changes, or with a [month] as `2026-07` the [older] newest of it and before, and the [newer]
     * ones that follow them. The folds that have one of [open] are unfolded.
     */
    suspend fun list(
        settings: HistorySettings,
        older: Int,
        month: String? = null,
        newer: Int = 0,
        open: Set<Long> = emptySet(),
    ): HistoryList {
        val filter = settings.filter()
        val anchored = month?.let { filter.upTo(it) } ?: filter
        val read = queries.before(anchored, older + 1)
        val shown = read.take(older)
        val following =
            if (month == null) emptyList() else queries.after(filter, newer + 1, shown.firstOrNull()?.id ?: 0)
        val facts = following.takeLast(newer) + shown
        val total = queries.total()
        val left = if (settings.filtered) total - queries.matching(filter) else 0
        return HistoryList(
            folded(worded(facts), open),
            newer = following.size > newer,
            older = read.size > older,
            leftOut = leftOut(settings, left),
            nothingYet = total == 0L,
        )
    }

    /** What the filters can be set to. */
    suspend fun choices(): HistoryChoices {
        val accounts = AccountQueries(database).snapshot()
        val setup = SetupQueries(database)
        val gone = queries.goneEntities().map { Pick(it.first, it.second) }
        val goneIds = gone.mapTo(mutableSetOf()) { it.id }
        return HistoryChoices(
            accounts =
                accounts.accounts
                    .mapNotNull { entry -> (entry.account.key as? AccountKey.Linked)?.let { Pick(it.id, entry.account.name) } }
                    .filterNot { it.id in goneIds }
                    .sortedBy { it.name.lowercase() },
            people =
                accounts.people
                    .map { Pick(it.id, it.name) }
                    .filterNot { it.id in goneIds }
                    .sortedBy { it.name.lowercase() },
            assets =
                setup
                    .assets()
                    .map { Pick(it.id, it.symbol) }
                    .filterNot { it.id in goneIds }
                    .sortedBy { it.name.lowercase() },
            categories =
                database.categoriesQueries
                    .activeCategories()
                    .awaitAsList()
                    .map { Pick(it.id, it.name) },
            gone = gone.sortedBy { it.name.lowercase() },
            goneCategories = queries.removedCategories().map { Pick(it.first, it.second) },
            sources =
                SourceQueries(database)
                    .listing()
                    .sources
                    .filter { it.name.isNotEmpty() }
                    .map { Pick(it.id, it.name) },
            devices = queries.devices().map { Pick(it.id, it.name) },
            months = queries.months().map { it to monthText(LocalDate.parse("$it-01")) },
        )
    }

    private suspend fun worded(facts: List<ChangeFacts>): List<Worded> {
        val undone = queries.changes(facts.mapNotNull { it.undid }.distinct()).associateBy { it.id }
        return facts.map { change ->
            val wording = wording(change, change.undid?.let(undone::get))
            val at = localTime(change.happenedAt)
            val undoneSince = change.undoneBy != null
            val about =
                listOfNotNull(
                    wording.under.takeIf { it.isNotEmpty() },
                    shortDay(at.date),
                    change.device,
                    "Undone".takeIf { undoneSince },
                ).joinToString(" · ")
            Worded(
                HistoryLine(change.id, monthText(at.date), wording.title, about),
                wording,
                at.date,
                change.device,
                undoneSince,
            )
        }
    }
}

private fun ChangeFilter.upTo(month: String): ChangeFilter {
    val next = LocalDate.parse("$month-01").plus(DatePeriod(months = 1)).toString()
    return copy(until = if (until.isEmpty() || next < until) next else until)
}

private fun leftOut(
    settings: HistorySettings,
    left: Long,
): String {
    if (left <= 0) return ""
    val others = "$left other ${if (left == 1L) "change is" else "changes are"} left out"
    return if (settings.mine) "Only what you did. $others" else others
}

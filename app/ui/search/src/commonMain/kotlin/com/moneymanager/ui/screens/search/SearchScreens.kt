package com.moneymanager.ui.screens.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.core.NotCountedRef
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.SearchRef
import com.moneymanager.presenter.core.TransactionRef
import com.moneymanager.presenter.parts.Standing
import com.moneymanager.presenter.search.FoundPayments
import com.moneymanager.presenter.search.Result
import com.moneymanager.presenter.search.SearchPages
import com.moneymanager.presenter.transactions.RowModel
import com.moneymanager.presenter.transactions.TransactionListRef
import com.moneymanager.query.TransactionFilter
import com.moneymanager.ui.components.Empty
import com.moneymanager.ui.components.FilterBar
import com.moneymanager.ui.components.LinkRow
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.Rule
import com.moneymanager.ui.components.Section
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.foundation.PageRead
import com.moneymanager.ui.foundation.PaneContent
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent
import com.moneymanager.ui.foundation.Screens
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

/** How many of a group are shown before "Show all". */
private const val SHOWN = 8

/** Words are searched for once nothing more is typed for this long. */
private const val PAUSE_MILLIS = 150L

/** The page of the one search over everything. */
class SearchScreens(
    private val pages: SearchPages,
) : Screens {
    override fun page(ref: PageRef): PaneContent? = if (ref == SearchRef) ({ SearchPage(pages) }) else null
}

@Composable
private fun PaneScope.SearchPage(pages: SearchPages) {
    var query by rememberSaveable { mutableStateOf("") }
    val box = remember { FocusRequester() }
    // To be typed in at once, unless one comes back to what was found.
    LaunchedEffect(Unit) { if (query.isEmpty()) box.requestFocus() }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp), Arrangement.spacedBy(8.dp)) {
        PageHeading("Search", back = back)
        FilterBar(
            query,
            onSearch = { query = it },
            hint = "A name, number, amount or file",
            modifier = Modifier.focusRequester(box),
        )
        if (query.isBlank()) {
            Words(
                "Accounts, people, files and payments. Old names, numbers and amounts are found too.",
                style = Theme.type.small,
                color = Theme.colours.quiet,
            )
        } else {
            Results(pages, query)
        }
    }
}

@Composable
private fun PaneScope.Results(
    pages: SearchPages,
    query: String,
) {
    val index by readCached("search.index", pages) { pages.index() }
    // The groups that are shown whole, for these words.
    var whole by remember(query) { mutableStateOf(emptySet<String>()) }
    ReadContent(index) { loaded ->
        // Read after the index so an in-memory database (one connection) never nests transactions.
        val payments by readCached("search.payments", pages, query) {
            delay(PAUSE_MILLIS.milliseconds)
            query to pages.payments(query)
        }
        val found = remember(loaded, query) { loaded.find(query) }
        val paid = (payments as? PageRead.Ready)?.value?.takeIf { it.first == query }?.second

        fun LazyListScope.group(
            title: String,
            results: List<Result>,
        ) {
            if (results.isEmpty()) return
            val all = title in whole
            item(title) { Section("$title (${results.size})", Modifier.padding(top = 14.dp)) {} }
            items(if (all) results else results.take(SHOWN), key = { "$title ${it.ref}" }) { result ->
                ListRow(
                    result.name,
                    about = result.about,
                    standing = result.standing,
                    amounts = result.amounts,
                    chosen = chosen == result.ref,
                    onClick = { open(result.ref) },
                )
                Rule()
            }
            if (!all && results.size > SHOWN) {
                item("$title all") { LinkRow("Show all ${results.size}", { whole = whole + title }) }
            }
        }
        val nothing = found.accounts.isEmpty() && found.people.isEmpty() && found.files.isEmpty()
        LazyColumn(Modifier.fillMaxWidth()) {
            group("Accounts", found.accounts)
            group("People", found.people)
            // Before the payments, which are many.
            group("Files", found.files)
            if (paid != null) payments(paid, this@Results)
            if (paid == null) {
                item("reading") { ReadContent(payments) {} }
            } else if (nothing && paid.list.rows.isEmpty() && paid.all == null) {
                item("nothing") { Empty("Nothing was found") }
            }
        }
    }
}

private fun LazyListScope.payments(
    paid: FoundPayments,
    scope: PaneScope,
) {
    if (paid.list.rows.isEmpty() && paid.all == null) return
    item("Payments") {
        Section("Payments", Modifier.padding(top = 14.dp)) {
            if (paid.said.isNotEmpty()) Words(paid.said, style = Theme.type.small, color = Theme.colours.quiet)
        }
    }
    items(paid.list.rows, key = { "payment ${it.key}" }) { row -> scope.Payment(row) }
    paid.all?.let { all ->
        item("all payments") {
            LinkRow(if (paid.list.rows.isEmpty()) "Look through all payments" else "All of these payments", { scope.open(all) })
        }
    }
}

@Composable
private fun PaneScope.Payment(row: RowModel) {
    val ref = if (row.waiting) NotCountedRef(row.id) else TransactionRef(row.id)
    ListRow(
        row.name,
        about = listOf(row.date, row.note).filter { it.isNotEmpty() }.joinToString("  ·  "),
        standing = Standing.DIFFERS.takeIf { row.waiting },
        amounts = row.amounts,
        note = if (row.waiting) "Not counted yet" else "",
        struck = row.struck,
        chosen = chosen == ref,
        onClick = { open(ref) },
    )
    // What happened around the one that is open.
    if (chosen == ref && !row.waiting) {
        LinkRow("Show it among all payments", { open(TransactionListRef(TransactionFilter(), at = row.id)) })
    }
    Rule()
}

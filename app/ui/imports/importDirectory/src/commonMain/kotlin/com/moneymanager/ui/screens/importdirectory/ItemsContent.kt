package com.moneymanager.ui.screens.importdirectory

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.moneymanager.presenter.core.TransactionRef
import com.moneymanager.presenter.imports.ItemLine
import com.moneymanager.presenter.imports.SourcePages
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.Standing
import com.moneymanager.query.RowFilter
import com.moneymanager.query.SourceSpot
import com.moneymanager.ui.components.FilterBar
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.Rule
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.foundation.PageRead
import com.moneymanager.ui.foundation.PaneScope

/** The items of a download with what became of each: those that couldn't be read at first, where there are any. */
@Composable
internal fun PaneScope.itemsContent(
    pages: SourcePages,
    source: Long,
    unread: Long,
    version: Any?,
    at: SourceSpot?,
    list: LazyListState,
): LazyListScope.() -> Unit {
    var picked by rememberSaveable(source, at) { mutableStateOf(at?.let { RowFilter.ALL }) }
    var words by rememberSaveable(source, at) { mutableStateOf("") }
    var shown by rememberSaveable(source, at) { mutableIntStateOf(ROWS) }
    // How many items are left out before those listed. It isn't known until the one opened at is found.
    var skipped by rememberSaveable(source, at) { mutableStateOf(if (at == null) 0 else null) }
    val found by readCached("sources.itemIndex", pages, source, version, at) { at?.let { pages.itemIndex(source, it) } }
    val index = (found as? PageRead.Ready)?.value
    val skip = skipped ?: (found as? PageRead.Ready)?.let { maxOf((index ?: 0) - AROUND, 0) }
    val filter = picked ?: if (unread > 0) RowFilter.UNREAD else RowFilter.ALL
    val result by readCached("sources.items", pages, source, version, shown, filter, words, skip) {
        skip?.let { pages.items(source, shown + 1, filter, words, it) }
    }
    val items: List<ItemLine>? = (result as? PageRead.Ready)?.value
    val marked = index?.let { "item ${it + 1}" }
    ScrollToMiddle(list, marked, ready = items != null)
    return content@{
        item("item filters") {
            FilterBar(
                words,
                {
                    words = it
                    skipped = 0
                },
                "Search the items",
                choices = {
                    OutcomePicker(filter, "All items") {
                        picked = it
                        skipped = 0
                    }
                },
            )
        }
        if (items == null) return@content
        if (items.isEmpty()) item("no items") { Words("No item is like that") }
        if (skip != null && skip > 0) {
            item("earlier") { TextAction(PageAction("Show earlier items") { skipped = maxOf(skip - ROWS, 0) }) }
        }
        val listed = items.take(shown)
        itemsIndexed(listed, key = { _, item -> "item ${item.number}" }) { index, item ->
            if (index == 0 || listed[index - 1].request != item.request) {
                Words(item.request, style = Theme.type.small, color = Theme.colours.quiet)
            }
            ListRow(
                item.says,
                chosen = "item ${item.number}" == marked,
                about = item.became,
                standing = Standing.DIFFERS.takeIf { item.unread },
                date = "${item.number}",
                onClick = item.transaction?.let { transaction -> ({ open(TransactionRef(transaction)) }) },
            )
            Rule()
        }
        if (items.size > shown) item("more") { TextAction(PageAction("Show more items") { shown += ROWS }) }
    }
}

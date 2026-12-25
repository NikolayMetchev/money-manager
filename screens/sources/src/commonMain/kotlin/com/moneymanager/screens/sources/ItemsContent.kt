package com.moneymanager.screens.sources

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.moneymanager.core.queries.RowFilter
import com.moneymanager.pages.frame.TransactionRef
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.parts.Standing
import com.moneymanager.pages.sources.ItemLine
import com.moneymanager.pages.sources.SourcePages
import com.moneymanager.screens.frame.PageRead
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.parts.FilterBar
import com.moneymanager.screens.parts.ListRow
import com.moneymanager.screens.parts.Rule
import com.moneymanager.screens.parts.TextAction
import com.moneymanager.screens.parts.Theme
import com.moneymanager.screens.parts.Words

/** The items of a download with what became of each: those that couldn't be read at first, where there are any. */
@Composable
internal fun PaneScope.itemsContent(
    pages: SourcePages,
    source: Long,
    unread: Long,
    version: Any?,
): LazyListScope.() -> Unit {
    var picked by rememberSaveable(source) { mutableStateOf<RowFilter?>(null) }
    var words by rememberSaveable(source) { mutableStateOf("") }
    var shown by rememberSaveable(source) { mutableIntStateOf(ROWS) }
    val filter = picked ?: if (unread > 0) RowFilter.UNREAD else RowFilter.ALL
    val result by read(pages, source, version, shown, filter, words) { pages.items(source, shown + 1, filter, words) }
    val items: List<ItemLine>? = (result as? PageRead.Ready)?.value
    return content@{
        item("item filters") {
            FilterBar(words, { words = it }, "Search the items", choices = { OutcomePicker(filter, "All items") { picked = it } })
        }
        if (items == null) return@content
        if (items.isEmpty()) item("no items") { Words("No item is like that") }
        val listed = items.take(shown)
        itemsIndexed(listed, key = { _, item -> "item ${item.number}" }) { index, item ->
            if (index == 0 || listed[index - 1].request != item.request) {
                Words(item.request, style = Theme.type.small, color = Theme.colours.quiet)
            }
            ListRow(
                item.says,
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

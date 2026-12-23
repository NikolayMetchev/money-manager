package com.moneymanager.screens.sources

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.core.queries.PdfPlace
import com.moneymanager.core.queries.RowFilter
import com.moneymanager.pages.frame.PageRef
import com.moneymanager.pages.frame.TransactionRef
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.parts.Standing
import com.moneymanager.pages.sources.RequestLine
import com.moneymanager.pages.sources.RowLine
import com.moneymanager.pages.sources.SourcePages
import com.moneymanager.pages.sources.TableContent
import com.moneymanager.screens.frame.PageRead
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.parts.FilterBar
import com.moneymanager.screens.parts.Folded
import com.moneymanager.screens.parts.ListRow
import com.moneymanager.screens.parts.PickerButton
import com.moneymanager.screens.parts.PickerRow
import com.moneymanager.screens.parts.PickerRows
import com.moneymanager.screens.parts.Rule
import com.moneymanager.screens.parts.TextAction
import com.moneymanager.screens.parts.Theme
import com.moneymanager.screens.parts.Words
import com.moneymanager.screens.why.drawnPage
import com.moneymanager.screens.why.pdfPage
import com.moneymanager.screens.why.pdfPageCount

/** How many rows of a file are shown at first, and how many more each time. */
private const val ROWS = 200

private val RowFilter.title: String
    get() =
        when (this) {
            RowFilter.ALL -> "All rows"
            RowFilter.UNREAD -> "Unread"
            RowFilter.PAYMENT -> "Payments"
            RowFilter.WAITING -> "Not counted yet"
            RowFilter.NOTHING -> "Nothing made of them"
        }

/** The rows of a file: those that couldn't be read at first, where there are any. */
@Composable
internal fun PaneScope.rowsContent(
    pages: SourcePages,
    source: Long,
    unread: Long,
    version: Any?,
): LazyListScope.() -> Unit {
    var picked by rememberSaveable(source) { mutableStateOf<RowFilter?>(null) }
    var words by rememberSaveable(source) { mutableStateOf("") }
    var shown by rememberSaveable(source) { mutableIntStateOf(ROWS) }
    val filter = picked ?: if (unread > 0) RowFilter.UNREAD else RowFilter.ALL
    val result by read(pages, source, version, shown, filter, words) { pages.rows(source, shown, filter, words) }
    val rows = (result as? PageRead.Ready)?.value
    return {
        item("row filters") {
            FilterBar(words, { words = it }, "Search the rows", choices = {
                PickerButton(filter.title, { _ ->
                    PickerRows(RowFilter.entries.map { PickerRow(it.title, marked = it == filter) { picked = it } })
                })
            })
        }
        if (rows != null) {
            if (rows.isEmpty()) item("no rows") { Words("No row is like that") }
            rows(rows) { open(it) }
            if (rows.size >= shown) item("more") { TextAction(PageAction("Show more rows") { shown += ROWS }) }
        }
    }
}

private fun LazyListScope.rows(
    rows: List<RowLine>,
    openRow: (PageRef) -> Unit,
) {
    items(rows, key = { "row ${it.position.sheet} ${it.position.row}" }) { row ->
        ListRow(
            row.values.joinToString("  ·  ") { [_, value] -> value },
            about = row.became,
            standing = Standing.DIFFERS.takeIf { row.unread },
            date = row.number,
            onClick = (row.event ?: row.transaction?.let(::TransactionRef))?.let { to -> ({ openRow(to) }) },
        )
        Rule()
    }
}

/** A PDF's pages, one at a time: the page itself, then the text that was read from it. */
@Composable
internal fun PaneScope.pagesContent(
    pages: SourcePages,
    source: Long,
    version: Any?,
): LazyListScope.() -> Unit {
    var index by rememberSaveable(source) { mutableIntStateOf(0) }
    val count by read(pages, source, version) { pages.pageCount(source) }
    val result by read(pages, source, version, index) { pages.page(source, index) }
    val read = (count as? PageRead.Ready)?.value
    // A file that nothing recognised has pages, though no text of it is kept.
    val unread = if (read == 0) pdfPageCount(source) { pages.fileBytes(source) } else 0
    val place = (result as? PageRead.Ready)?.value ?: PdfPlace(index.toLong(), "", emptyList()).takeIf { index < unread }
    val picture = drawnPage(source, place) { pages.fileBytes(source) }
    val total = if (read == 0) unread else read ?: 0
    return {
        if (total == 0 && count is PageRead.Ready) item("no pages") { Words("No page of this file can be shown") }
        if (total > 1) {
            item("turn") {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp)) {
                    Words("Page ${index + 1} of $total", Modifier.weight(1f), Theme.type.heading)
                    TextAction(PageAction("Previous page", index > 0) { index-- })
                    TextAction(PageAction("Next page", index < total - 1) { index++ })
                }
            }
        }
        picture?.let { pdfPage(it) }
    }
}

/** The tables of a database file, one at a time, as the file holds them. */
@Composable
internal fun PaneScope.tablesContent(
    pages: SourcePages,
    source: Long,
): LazyListScope.() -> Unit {
    var name by rememberSaveable(source) { mutableStateOf("") }
    var shown by rememberSaveable(source, name) { mutableIntStateOf(ROWS) }
    val result by read(pages, source, name, shown) { pages.table(source, name, shown) }
    val read = result as? PageRead.Ready
    val failed = (result as? PageRead.Failed)?.reason
    val table: TableContent? = read?.value
    return content@{
        if (table == null) {
            if (read != null || failed != null) {
                item("no tables") { Words(failed ?: "No table of this file can be read here") }
            }
            return@content
        }
        item("tables") {
            PickerButton("Table ${table.table}", { query ->
                PickerRows(
                    table.tables
                        .filter { it.contains(query.trim(), ignoreCase = true) }
                        .map { PickerRow(it, marked = it == table.table) { name = it } },
                )
            })
        }
        if (table.rows.isEmpty()) item("empty") { Words("The table is empty") }
        items(table.rows.size) { index ->
            ListRow(table.rows[index].joinToString("  ·  ") { [column, value] -> "$column $value" }, date = "${index + 1}")
            Rule()
        }
        if (table.more) item("more") { TextAction(PageAction("Show more rows") { shown += ROWS }) }
    }
}

/** What a download asked: each request, which opens to its headers and the whole answer. */
@Composable
internal fun PaneScope.requestsContent(
    pages: SourcePages,
    source: Long,
    version: Any?,
): LazyListScope.() -> Unit {
    var opened by rememberSaveable(source) { mutableStateOf(emptyList<Int>()) }
    val result by read(pages, source, version) { pages.requests(source) }
    val requests: List<RequestLine> = (result as? PageRead.Ready)?.value.orEmpty()
    return {
        requests.forEachIndexed { index, request ->
            val open = index in opened
            item("request $index") {
                Folded(
                    request.title,
                    open,
                    { opened = if (open) opened - index else opened + index },
                    // An address can be long, and takes the whole line.
                    named = true,
                ) {}
            }
            if (open) {
                item("about $index") { Words(request.about, style = Theme.type.small, color = Theme.colours.quiet) }
                items(request.headers.size) { Words(request.headers[it], style = Theme.type.small, color = Theme.colours.quiet) }
                if (request.answer.isEmpty()) item("not kept $index") { Words("The answer isn't kept") }
                items(request.answer.size) { Words(request.answer[it], style = Theme.type.small) }
            }
        }
    }
}

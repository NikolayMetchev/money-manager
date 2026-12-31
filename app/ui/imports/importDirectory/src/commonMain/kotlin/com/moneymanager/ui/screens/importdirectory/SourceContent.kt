package com.moneymanager.ui.screens.importdirectory

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.imports.RequestLine
import com.moneymanager.presenter.imports.SourcePages
import com.moneymanager.presenter.imports.SourceRequestRef
import com.moneymanager.presenter.imports.TableContent
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.query.PdfPlace
import com.moneymanager.ui.components.DetailPage
import com.moneymanager.ui.components.Folded
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.PickerButton
import com.moneymanager.ui.components.PickerRow
import com.moneymanager.ui.components.PickerRows
import com.moneymanager.ui.components.Rule
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.foundation.PageRead
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent
import com.moneymanager.ui.screens.why.drawnPage
import com.moneymanager.ui.screens.why.pdfPage
import com.moneymanager.ui.screens.why.pdfPageCount

/** How many rows of a file are shown at first, and how many more each time. */
internal const val ROWS = 200

/** A PDF's pages, one at a time: the page itself, then the text that was read from it. */
@Composable
internal fun PaneScope.pagesContent(
    pages: SourcePages,
    source: Long,
    version: Any?,
): LazyListScope.() -> Unit {
    var index by rememberSaveable(source) { mutableIntStateOf(0) }
    val count by readCached("sources.pageCount", pages, source, version) { pages.pageCount(source) }
    val result by readCached("sources.page", pages, source, version, index) { pages.page(source, index) }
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
    val result by readCached("sources.table", pages, source, name, shown) { pages.table(source, name, shown) }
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
    val result by readCached("sources.requests", pages, source, version) { pages.requests(source) }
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
            if (open) requestDetails(request, index.toString())()
        }
    }
}

@Composable
internal fun PaneScope.RequestPage(
    pages: SourcePages,
    ref: SourceRequestRef,
) {
    val result by readCached("sources.request", pages, ref) { pages.request(ref) }
    ReadContent(result) { request ->
        if (request == null) {
            DetailPage("This request is gone", back = back)
        } else {
            DetailPage(request.title, facts = listOfNotNull(ref.path?.let { "Response item $it" }), back = back) {
                requestDetails(request, "saved")()
            }
        }
    }
}

private fun requestDetails(
    request: RequestLine,
    key: String,
): LazyListScope.() -> Unit =
    {
        item("about $key") { Words(request.about, style = Theme.type.small, color = Theme.colours.quiet) }
        items(request.headers.size) { Words(request.headers[it], style = Theme.type.small, color = Theme.colours.quiet) }
        if (request.answer.isEmpty()) item("not kept $key") { Words("The answer isn't kept") }
        items(request.answer.size) { Words(request.answer[it], style = Theme.type.small) }
    }

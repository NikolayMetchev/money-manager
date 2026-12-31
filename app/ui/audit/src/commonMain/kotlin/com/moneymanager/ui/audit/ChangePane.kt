package com.moneymanager.ui.audit

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.core.ChangeRef
import com.moneymanager.presenter.core.TransactionRef
import com.moneymanager.presenter.history.ChangePage
import com.moneymanager.presenter.history.KindGroup
import com.moneymanager.presenter.history.NameLine
import com.moneymanager.presenter.history.PaymentRow
import com.moneymanager.presenter.history.Pick
import com.moneymanager.presenter.history.narrowed
import com.moneymanager.presenter.imports.SourceRef
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.ui.components.DetailPage
import com.moneymanager.ui.components.FilterBar
import com.moneymanager.ui.components.Folded
import com.moneymanager.ui.components.LinkRow
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.PageColumn
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.PickerButton
import com.moneymanager.ui.components.PickerRow
import com.moneymanager.ui.components.PickerRows
import com.moneymanager.ui.components.Rule
import com.moneymanager.ui.components.Section
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.components.WorkingOut
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent
import com.moneymanager.ui.screens.importdirectory.ReportContent

/** How many payments of a list are shown at first, and how many more each time. */
private const val PART = 100

/** With more payments than this, the lists can be searched. */
private const val SEARCHED_FROM = 10

@Composable
internal fun PaneScope.ChangePane(
    screens: HistoryScreens,
    ref: ChangeRef,
) {
    val undoing = screens.undoing?.takeIf { it.change == ref.change }
    if (undoing != null) {
        val step = undoing.step
        val view = step?.view
        if (view != null) {
            PageColumn { ReportContent(view, closes = false) }
        } else {
            PageColumn {
                PageHeading("What undoing it will do", back = back)
                if (step == null) {
                    WorkingOut()
                } else {
                    Words(step.refused)
                    TextAction(PageAction("Close") { screens.dismissUndo() })
                }
            }
        }
        return
    }
    val result by readCached("audit.changes.change", screens, ref.change) { screens.changes.change(ref.change) }
    ReadContent(result) { page ->
        if (page == null) {
            DetailPage("This change is gone", back = back)
        } else {
            Change(screens, page)
        }
    }
}

@Composable
private fun PaneScope.Change(
    screens: HistoryScreens,
    page: ChangePage,
) {
    var search by rememberSaveable(page.change) { mutableStateOf("") }
    var account by rememberSaveable(page.change) { mutableStateOf(0L) }
    var open by rememberSaveable(page.change) { mutableStateOf(emptyList<String>()) }
    var shown by rememberSaveable(page.change) { mutableStateOf(PART) }
    val madeOpen = page.made == 1L || "made" in open
    val made by readCached("audit.changedRows", screens, page.change, madeOpen, shown, search, account) {
        if (madeOpen) screens.changes.made(page.change, shown, search, account) else emptyList()
    }

    fun toggle(key: String) {
        open = if (key in open) open - key else open + key
    }
    DetailPage(
        page.title,
        facts = page.facts,
        actions = listOfNotNull(page.undo?.let { label -> PageAction(label, writes = true) { screens.undo(page.change) } }),
        back = back,
        answer = {
            Words(page.answer)
            if (page.whyNot.isNotEmpty()) {
                Words(page.whyNot, Modifier.padding(top = 4.dp), Theme.type.small, Theme.colours.quiet)
            }
        },
        verdict = listOf(page.verdict),
    ) {
        items(page.links.size) { index ->
            val link = page.links[index]
            LinkRow(link.says, { open(ChangeRef(link.change)) })
        }
        if (page.changed + page.made > SEARCHED_FROM) {
            item("narrow") { Narrow(search, { search = it }, page.accounts, account) { account = it } }
        }
        changed(this, page, search, account, open, ::toggle)
        if (page.made > 0) {
            item("made") {
                if (page.made == 1L) {
                    ReadContent(made) { rows -> Section("New") { Payments(rows, page.change) } }
                } else {
                    Folded("New", "made" in open, { toggle("made") }, says = "${page.made}", named = true) {
                        ReadContent(made) { rows ->
                            Column {
                                Payments(rows, page.change)
                                if (rows.size >= shown) TextAction(PageAction("Show more") { shown += PART })
                            }
                        }
                    }
                }
            }
        }
        gone(this, narrowed(page.gone, search, account), open, ::toggle)
        lines(this, "Accounts and names", "names", page.names, open, ::toggle, page.nameCount)
        lines(this, "Categories", "categories", page.categories, open, ::toggle)
        if (page.sources.isNotEmpty() || page.decided.isNotEmpty()) {
            item("why") {
                Section("Why", Modifier.padding(top = 14.dp)) {
                    for (line in page.decided) Words(line, Modifier.padding(vertical = 4.dp))
                    for (source in page.sources.take(PART)) {
                        LinkRow(source.name.ifEmpty { "A source" }, { open(SourceRef(source.source)) }, says = "Source")
                        Rule()
                    }
                }
            }
        }
    }
}

private fun PaneScope.lines(
    list: LazyListScope,
    title: String,
    key: String,
    lines: List<NameLine>,
    open: List<String>,
    toggle: (String) -> Unit,
    count: Int = lines.size,
) {
    if (lines.isEmpty()) return
    list.item(key) {
        Folded(title, key in open, { toggle(key) }, says = "$count", named = true) {
            Column {
                for (line in lines) {
                    val ref = line.ref
                    if (ref == null) {
                        Words(line.says, Modifier.padding(vertical = 3.dp))
                    } else {
                        LinkRow(line.says, { open(ref) })
                    }
                }
            }
        }
    }
}

/** The payments that changed, by what differs. */
private fun PaneScope.changed(
    list: LazyListScope,
    page: ChangePage,
    search: String,
    account: Long,
    open: List<String>,
    toggle: (String) -> Unit,
) {
    val kinds =
        page.kinds.mapNotNull { kind ->
            val rows = narrowed(kind.rows, search, account)
            if (rows.isEmpty()) null else kind to rows
        }
    if (kinds.isEmpty()) return
    list.item("changed") {
        Section("Changed", aside = "${page.changed}") {
            for ([kind, rows] in kinds) Kind(page.change, kind, rows, "kind ${kind.key}" in open) { toggle("kind ${kind.key}") }
        }
    }
}

@Composable
private fun PaneScope.Kind(
    change: Long,
    kind: KindGroup,
    rows: List<PaymentRow>,
    open: Boolean,
    toggle: () -> Unit,
) {
    var shown by rememberSaveable(kind.key) { mutableStateOf(PART) }
    // One payment is shown as itself.
    if (rows.size == 1) {
        Words(kind.title, Modifier.padding(top = 6.dp), Theme.type.heading)
        Payments(rows, change)
        return
    }
    val says = listOfNotNull("${rows.size}", kind.example.takeIf { !open && it.isNotEmpty() }).joinToString(" · ")
    Folded(kind.title, open, { toggle() }, says = says, named = true) {
        Column {
            for (line in kind.before) Words(line, style = Theme.type.small, color = Theme.colours.quiet)
            Payments(rows.take(shown), change)
            if (rows.size > shown) TextAction(PageAction("Show more") { shown += PART })
        }
    }
}

private fun PaneScope.gone(
    list: LazyListScope,
    rows: List<PaymentRow>,
    open: List<String>,
    toggle: (String) -> Unit,
) {
    if (rows.isEmpty()) return
    list.item("gone") {
        if (rows.size == 1) {
            Section("Gone") { Payments(rows) }
        } else {
            Folded("Gone", "gone" in open, { toggle("gone") }, says = "${rows.size}", named = true) {
                Column { Payments(rows.take(PART)) }
            }
        }
    }
}

@Composable
private fun PaneScope.Payments(
    rows: List<PaymentRow>,
    change: Long? = null,
) {
    for (row in rows) {
        ListRow(
            row.text,
            about = listOf(row.date, row.note).filter { it.isNotEmpty() }.joinToString(" · "),
            amounts = row.amounts,
            onClick = row.transaction?.let { id -> ({ open(TransactionRef(id, change = change)) }) },
        )
        Rule()
    }
}

@Composable
private fun Narrow(
    search: String,
    onSearch: (String) -> Unit,
    accounts: List<Pick>,
    account: Long,
    onAccount: (Long) -> Unit,
) {
    FilterBar(search, onSearch, "Search these payments") {
        PickerButton(accounts.firstOrNull { it.id == account }?.name ?: "Any account", { query ->
            PickerRows(
                accounts
                    .filter { it.name.contains(query, ignoreCase = true) }
                    .map { PickerRow(it.name, marked = it.id == account) { onAccount(it.id) } },
                listOf(PickerRow("Any account") { onAccount(0) }),
            )
        })
    }
}

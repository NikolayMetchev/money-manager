package com.moneymanager.screens.sources

import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.moneymanager.core.queries.SourceKind
import com.moneymanager.core.queries.SourceSpot
import com.moneymanager.core.queries.SourceState
import com.moneymanager.pages.accounts.AccountRef
import com.moneymanager.pages.accounts.UnidentifiedRef
import com.moneymanager.pages.frame.ChangeRef
import com.moneymanager.pages.frame.StrategyRef
import com.moneymanager.pages.frame.TypePayRef
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.sources.ContentView
import com.moneymanager.pages.sources.ReportRef
import com.moneymanager.pages.sources.Runs
import com.moneymanager.pages.sources.SourcePage
import com.moneymanager.pages.sources.SourcePages
import com.moneymanager.pages.sources.SourceRef
import com.moneymanager.pages.sources.TypingRef
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.frame.ReadContent
import com.moneymanager.screens.parts.AskDialog
import com.moneymanager.screens.parts.Choices
import com.moneymanager.screens.parts.DetailPage
import com.moneymanager.screens.parts.FoldedPart
import com.moneymanager.screens.parts.LinkRow
import com.moneymanager.screens.parts.Rule
import com.moneymanager.screens.parts.Words
import com.moneymanager.screens.parts.rememberCopy

@Composable
internal fun PaneScope.SourcePageContent(
    pages: SourcePages,
    runs: Runs,
    ref: SourceRef,
    /** The row or item to open the source at, with the filters off. */
    at: SourceSpot? = null,
) {
    val run by runs.state.collectAsState()
    var picked by rememberSaveable(ref.source, at) { mutableStateOf(ContentView.ROWS) }
    val list = rememberLazyListState()
    val result by read(pages, ref.source, run) {
        val page = pages.source(ref.source)
        val kind = page?.overview?.source?.kind
        val views = if (kind == SourceKind.FILE || kind == SourceKind.DOWNLOAD) pages.views(ref.source) else emptyList()
        page to views
    }
    var erasing by rememberSaveable(ref.source) { mutableStateOf(false) }
    val export = rememberExport(pages)
    val copy = rememberCopy()
    ReadContent(result) { [page, views] ->
        if (page == null) {
            DetailPage("This source is gone", back = back)
            return@ReadContent
        }
        val source = page.overview.source
        if (erasing) {
            AskDialog(
                "Erase ${source.name}?",
                listOf("What it said is deleted for good. This can't be undone."),
                PageAction("Erase", writes = true) {
                    erasing = false
                    runs.erase(source.key)
                },
                PageAction("Cancel") { erasing = false },
            )
        }
        val view = picked.takeIf { it in views } ?: views.firstOrNull() ?: ContentView.ROWS
        val content =
            when {
                view == ContentView.ITEMS -> itemsContent(pages, ref.source, source.unread, run, at, list)
                view == ContentView.REQUESTS -> requestsContent(pages, ref.source, run)
                source.kind != SourceKind.FILE -> null
                view == ContentView.PAGES -> pagesContent(pages, ref.source, run)
                view == ContentView.TABLES -> tablesContent(pages, ref.source)
                else -> rowsContent(pages, ref.source, source.unread, run, (at as? SourceSpot.Row)?.position, list)
            }
        DetailPage(
            source.name,
            facts = page.facts,
            actions =
                actions(page, runs) { erasing = true } +
                    listOfNotNull(
                        PageAction("Type what it says", writes = true) { open(TypingRef(ref.source)) }
                            .takeIf { page.pdf && source.state != SourceState.REMOVED },
                        PageAction("Type it as a payslip or P60", writes = true) { open(TypePayRef(ref.source)) }
                            .takeIf { page.typedAsPay },
                        source.strategy?.let { name ->
                            PageAction("How it is read") { open(StrategyRef(name, ref.source)) }
                        },
                        PageAction("Export") { export(listOf(ref.source)) }
                            .takeIf { source.kind == SourceKind.FILE || source.kind == SourceKind.DOWNLOAD },
                        PageAction("Copy what went wrong") { copy(page.errors.joinToString("\n")) }
                            .takeIf { page.errors.isNotEmpty() },
                    ),
            back = back,
            state = list,
            answer = { Words(page.answer) },
            verdict = page.verdict,
            history =
                FoldedPart {
                    for (line in page.history) LinkRow(line.says, { open(ChangeRef(line.change)) })
                }.takeIf { page.history.isNotEmpty() },
        ) {
            if (page.overview.accounts.isNotEmpty()) {
                items(page.overview.accounts, key = { "account ${it.name} ${it.id}" }) { account ->
                    LinkRow(
                        account.name,
                        { open(account.id?.let { AccountRef(it) } ?: UnidentifiedRef(account.name)) },
                        says = "Account",
                    )
                    Rule()
                }
            }
            page.unread?.let { unreadContent(it, runs, ref.source)(this) }
            if (views.size > 1) {
                item("views") { Choices(views, view, { picked = it }, { it.title }) }
            }
            content?.invoke(this)
        }
    }
}

private fun PaneScope.actions(
    page: SourcePage,
    runs: Runs,
    erase: () -> Unit,
): List<PageAction> {
    val source = page.overview.source

    fun report(start: () -> Unit) {
        start()
        open(ReportRef)
    }
    return when (source.state) {
        SourceState.NOT_ADDED -> {
            listOfNotNull(
                PageAction("Add it", writes = true) { report { runs.readAgain(setOf(source.key)) } }
                    .takeIf { page.unread?.fits != false },
                PageAction("Leave it out", writes = true) { runs.leaveOutFile(source.key) },
            )
        }

        SourceState.REMOVED -> {
            listOf(
                PageAction("Restore…", writes = true) { report { runs.restore(setOf(source.key)) } },
                PageAction("Erase…", run = erase, writes = true),
            )
        }

        SourceState.IN_USE -> {
            listOf(
                PageAction("Read again", writes = true) { report { runs.readAgain(setOf(source.key)) } },
                PageAction("Remove…", writes = true) { report { runs.remove(setOf(source.key)) } },
            )
        }
    }
}

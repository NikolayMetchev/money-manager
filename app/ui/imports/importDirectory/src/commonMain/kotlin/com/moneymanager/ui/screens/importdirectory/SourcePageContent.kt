package com.moneymanager.ui.screens.importdirectory

import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.moneymanager.presenter.accounts.AccountRef
import com.moneymanager.presenter.accounts.UnidentifiedRef
import com.moneymanager.presenter.core.ChangeRef
import com.moneymanager.presenter.core.StrategyRef
import com.moneymanager.presenter.core.TypePayRef
import com.moneymanager.presenter.imports.ContentView
import com.moneymanager.presenter.imports.ReportRef
import com.moneymanager.presenter.imports.Runs
import com.moneymanager.presenter.imports.SourcePage
import com.moneymanager.presenter.imports.SourcePages
import com.moneymanager.presenter.imports.SourceRef
import com.moneymanager.presenter.imports.TypingRef
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.query.SourceKind
import com.moneymanager.query.SourceSpot
import com.moneymanager.query.SourceState
import com.moneymanager.ui.components.AskDialog
import com.moneymanager.ui.components.Choices
import com.moneymanager.ui.components.DetailPage
import com.moneymanager.ui.components.FoldedPart
import com.moneymanager.ui.components.LinkRow
import com.moneymanager.ui.components.Rule
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.components.rememberCopy
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent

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
    val result by readCached("sources.details", pages, ref.source, run.readKey) {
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
                "Erase ${source.displayName}?",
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
                view == ContentView.ITEMS -> itemsContent(pages, ref.source, source.unread, run.readKey, at, list)
                view == ContentView.REQUESTS -> requestsContent(pages, ref.source, run.readKey)
                source.kind != SourceKind.FILE -> null
                view == ContentView.PAGES -> pagesContent(pages, ref.source, run.readKey)
                view == ContentView.TABLES -> tablesContent(pages, ref.source)
                else -> rowsContent(pages, ref.source, source.unread, run.readKey, (at as? SourceSpot.Row)?.position, list)
            }
        DetailPage(
            source.displayName,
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

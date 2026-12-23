package com.moneymanager.screens.sources

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.moneymanager.core.queries.SourceKind
import com.moneymanager.core.queries.SourceState
import com.moneymanager.pages.accounts.AccountRef
import com.moneymanager.pages.accounts.UnidentifiedRef
import com.moneymanager.pages.frame.ChangeRef
import com.moneymanager.pages.frame.StrategyRef
import com.moneymanager.pages.frame.TransactionRef
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.parts.Standing
import com.moneymanager.pages.sources.ReportRef
import com.moneymanager.pages.sources.Runs
import com.moneymanager.pages.sources.SourcePage
import com.moneymanager.pages.sources.SourcePages
import com.moneymanager.pages.sources.SourceRef
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.frame.ReadContent
import com.moneymanager.screens.parts.AskDialog
import com.moneymanager.screens.parts.DetailPage
import com.moneymanager.screens.parts.FoldedPart
import com.moneymanager.screens.parts.LinkRow
import com.moneymanager.screens.parts.ListRow
import com.moneymanager.screens.parts.Rule
import com.moneymanager.screens.parts.TextAction
import com.moneymanager.screens.parts.Words

/** How many rows of a file are shown at first, and how many more each time. */
private const val ROWS = 200

@Composable
internal fun PaneScope.SourcePageContent(
    pages: SourcePages,
    runs: Runs,
    ref: SourceRef,
) {
    val run by runs.state.collectAsState()
    var shown by rememberSaveable(ref.source) { mutableStateOf(ROWS) }
    val result by read(pages, ref.source, run, shown) {
        val page = pages.source(ref.source)
        val kind = page?.overview?.source?.kind
        Triple(
            page,
            if (kind == SourceKind.FILE) pages.rows(ref.source, shown) else emptyList(),
            if (kind == SourceKind.DOWNLOAD) pages.requests(ref.source) else emptyList(),
        )
    }
    var erasing by rememberSaveable(ref.source) { mutableStateOf(false) }
    ReadContent(result) { [page, rows, requests] ->
        if (page == null) {
            DetailPage("This source is gone", back = back)
            return@ReadContent
        }
        val source = page.overview.source
        if (erasing) {
            AskDialog(
                "Erase ${source.name}?",
                listOf("What it said is deleted for good. This can't be undone."),
                PageAction("Erase") {
                    erasing = false
                    runs.erase(source.key)
                },
                PageAction("Cancel") { erasing = false },
            )
        }
        DetailPage(
            source.name,
            facts = page.facts,
            actions =
                actions(page, runs) { erasing = true } +
                    listOfNotNull(
                        source.strategy?.let { name ->
                            PageAction("How it is read") { open(StrategyRef(name, ref.source)) }
                        },
                    ),
            back = back,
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
            items(rows, key = { "row ${it.position.sheet} ${it.position.row}" }) { row ->
                ListRow(
                    row.values.joinToString("  ·  ") { [_, value] -> value },
                    about = row.became,
                    standing = Standing.DIFFERS.takeIf { row.unread },
                    date = row.number,
                    onClick = row.transaction?.let { id -> ({ open(TransactionRef(id)) }) },
                )
                Rule()
            }
            if (rows.size >= shown - 1) more { shown += ROWS }
            items(requests) { request ->
                ListRow("${request.method} ${request.url}", about = request.response?.take(ANSWER) ?: "The answer isn't kept")
                Rule()
            }
        }
    }
}

private const val ANSWER = 400

private fun LazyListScope.more(show: () -> Unit) {
    item("more") { TextAction(PageAction("Show more rows", run = show)) }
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
        SourceState.REMOVED -> {
            listOf(
                PageAction("Restore…") { report { runs.restore(source.key) } },
                PageAction("Erase…", run = erase),
            )
        }

        else -> {
            listOfNotNull(
                PageAction("Read again") { report { runs.readAgain(setOf(source.key)) } },
                PageAction("Remove…") { report { runs.remove(source.key) } }.takeIf { source.state == SourceState.IN_USE },
            )
        }
    }
}

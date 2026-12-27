package com.moneymanager.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.domain.model.CatalogueKind
import com.moneymanager.presenter.imports.ReportRef
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.setup.CatalogueLine
import com.moneymanager.presenter.setup.CataloguePage
import com.moneymanager.presenter.setup.CataloguePages
import com.moneymanager.strategycatalog.CatalogueState
import com.moneymanager.strategycatalog.DifferingPart
import com.moneymanager.ui.components.AppDialog
import com.moneymanager.ui.components.Empty
import com.moneymanager.ui.components.FilterBar
import com.moneymanager.ui.components.Form
import com.moneymanager.ui.components.Loading
import com.moneymanager.ui.components.PageColumn
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.Problem
import com.moneymanager.ui.components.Remark
import com.moneymanager.ui.components.Rule
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.foundation.PaneScope
import kotlinx.coroutines.launch

/**
 * The published catalogue: what there is, where each stands here, and adding it. It is Set-up's page and the wizard's
 * step, so it draws no heading of its own. With [onReview], adding or updating a list of assets shows a report first.
 */
@Composable
fun CatalogueContent(
    pages: CataloguePages,
    onReview: ((CatalogueLine) -> Unit)? = null,
) {
    var search by remember { mutableStateOf("") }
    var attempt by remember { mutableStateOf(0) }
    var working by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf<String?>(null) }
    var comparing by remember { mutableStateOf<Pair<CatalogueLine, List<DifferingPart>>?>(null) }
    val page by produceState<CataloguePage?>(null, attempt) { value = pages.page(refresh = attempt > 0) }
    val scope = rememberCoroutineScope()

    fun add(lines: List<CatalogueLine>) {
        working = true
        failed = null
        scope.launch {
            failed = pages.add(lines)
            working = false
            attempt++
        }
    }

    fun chose(line: CatalogueLine) {
        if (line.item.entry.kind == CatalogueKind.ASSETS && onReview != null) {
            onReview(line)
        } else if (line.item.state == CatalogueState.NOT_ADDED) {
            add(listOf(line))
        } else {
            // What would be replaced is shown first.
            scope.launch {
                runCatchingCancellable { pages.differences(line) }
                    .fold({ comparing = line to it }, { failed = it.message })
            }
        }
    }

    val shown = page ?: return Loading(what = "Reading the catalogue")
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
        shown.problem?.let { Problem(it, retry = PageAction("Try again") { attempt++ }) }
        if (shown.lines.isEmpty()) return
        FilterBar(search, { search = it }, "Find in the catalogue")
        failed?.let { Problem(it) }
        if (working) Loading(what = "Adding")
        val lines = shown.matching(search)
        if (lines.isEmpty()) Empty("Nothing matches")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            if (shown.addable.isNotEmpty()) {
                TextAction(PageAction("Add all (${shown.addable.size})", !working, writes = true) { add(shown.addable) })
            }
            if (shown.updatable.isNotEmpty()) {
                TextAction(PageAction("Update all (${shown.updatable.size})", !working, writes = true) { add(shown.updatable) })
            }
        }
        lines.forEach { line ->
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Words(line.name, Modifier.weight(1f), Theme.type.name)
                Words(line.says, style = Theme.type.small, color = Theme.colours.quiet)
                line.offers?.let { offer -> TextAction(PageAction(offer, !working, writes = true) { chose(line) }) }
            }
            Rule()
        }
    }
    comparing?.let { [line, parts] ->
        AppDialog(line.name, onDismiss = { comparing = null }) {
            Form(
                PageAction(if (line.offers == "Compare") "Take the published one" else line.offers.orEmpty(), writes = true) {
                    comparing = null
                    add(listOf(line))
                },
                { comparing = null },
            ) {
                if (parts.isEmpty()) Remark("Nothing that shows differs") else Differences(parts, there = "Published")
            }
        }
    }
}

@Composable
internal fun PaneScope.CataloguePane(
    pages: CataloguePages,
    outside: SetupOutside?,
) {
    PageColumn {
        PageHeading("Catalogue", back = back)
        CatalogueContent(
            pages,
            outside?.let { out ->
                { line ->
                    out.review { pages.review(line) }
                    open(ReportRef)
                }
            },
        )
    }
}

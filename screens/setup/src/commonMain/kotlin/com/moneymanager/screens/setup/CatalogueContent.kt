package com.moneymanager.screens.setup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.setup.CatalogueLine
import com.moneymanager.pages.setup.CataloguePage
import com.moneymanager.pages.setup.CataloguePages
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.parts.Empty
import com.moneymanager.screens.parts.FilterBar
import com.moneymanager.screens.parts.Loading
import com.moneymanager.screens.parts.PageColumn
import com.moneymanager.screens.parts.PageHeading
import com.moneymanager.screens.parts.Problem
import com.moneymanager.screens.parts.Rule
import com.moneymanager.screens.parts.TextAction
import com.moneymanager.screens.parts.Theme
import com.moneymanager.screens.parts.Words
import kotlinx.coroutines.launch

/**
 * The published catalogue: what there is, where each stands here, and adding it. It is Set-up's page and the wizard's
 * step, so it draws no heading of its own.
 */
@Composable
fun CatalogueContent(pages: CataloguePages) {
    var search by remember { mutableStateOf("") }
    var attempt by remember { mutableStateOf(0) }
    var working by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf<String?>(null) }
    val page by produceState<CataloguePage?>(null, attempt) { value = pages.page() }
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

    val shown = page
    if (shown == null) {
        Loading(what = "Reading the catalogue")
        return
    }
    val problem = shown.problem
    if (problem != null) {
        Problem(problem, retry = PageAction("Try again") { attempt++ })
        return
    }
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
        FilterBar(search, { search = it }, "Find in the catalogue")
        failed?.let { Problem(it) }
        if (working) Loading(what = "Adding")
        val lines = shown.matching(search)
        if (lines.isEmpty()) Empty("Nothing matches")
        if (shown.addable.isNotEmpty()) {
            TextAction(PageAction("Add all (${shown.addable.size})", !working, writes = true) { add(shown.addable) })
        }
        lines.forEach { line ->
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Words(line.name, Modifier.weight(1f), Theme.type.name)
                Words(line.says, style = Theme.type.small, color = Theme.colours.quiet)
                line.offers?.let { offer -> TextAction(PageAction(offer, !working, writes = true) { add(listOf(line)) }) }
            }
            Rule()
        }
    }
}

@Composable
internal fun PaneScope.CataloguePane(pages: CataloguePages) {
    PageColumn {
        PageHeading("Catalogue", back = back)
        CatalogueContent(pages)
    }
}

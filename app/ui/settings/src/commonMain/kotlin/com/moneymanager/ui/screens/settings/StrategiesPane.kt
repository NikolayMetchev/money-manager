package com.moneymanager.ui.screens.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.compose.filepicker.rememberFilePicker
import com.moneymanager.presenter.core.AddStrategyRef
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.Standing
import com.moneymanager.presenter.setup.SetupPage
import com.moneymanager.presenter.setup.SetupPages
import com.moneymanager.presenter.setup.SetupRef
import com.moneymanager.presenter.setup.StrategyFileAddition
import com.moneymanager.presenter.setup.StrategyPageRef
import com.moneymanager.presenter.setup.StrategyRow
import com.moneymanager.ui.components.AppDialog
import com.moneymanager.ui.components.Empty
import com.moneymanager.ui.components.FilterBar
import com.moneymanager.ui.components.Folded
import com.moneymanager.ui.components.Form
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.PageColumn
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.Remark
import com.moneymanager.ui.components.Section
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent
import kotlinx.coroutines.launch

/** The strategies, those in use first, each with a page of its own. */
@Composable
internal fun PaneScope.StrategiesPane(pages: SetupPages) {
    var changed by rememberSaveable { mutableStateOf(0) }
    val result by read(pages, changed) { pages.strategies.list() }
    var find by rememberSaveable { mutableStateOf("") }
    var rest by rememberSaveable { mutableStateOf(false) }
    var addition by remember { mutableStateOf<StrategyFileAddition?>(null) }
    val scope = rememberCoroutineScope()
    val file =
        rememberFilePicker(listOf("application/json", "*/*")) { picked ->
            if (picked != null) scope.launch { addition = pages.strategies.preview(picked.content) }
        }
    val make = PageAction("Add a strategy", writes = true) { open(AddStrategyRef) }
    val add = PageAction("Add from a file", writes = true) { file.launch() }
    val catalogue = PageAction("From catalogue") { open(SetupRef(SetupPage.CATALOGUE)) }
    ReadContent(result) { strategies ->
        PageColumn {
            PageHeading("Strategies", actions = listOfNotNull(make, add, catalogue.takeIf { pages.catalogue != null }), back = back)
            FilterBar(find, { find = it }, "Find a strategy", Modifier.padding(vertical = 4.dp))
            pages.sharing?.let { sharing -> SharingContent(sharing, pages.connections?.vault) { changed++ } }
            val found = strategies.filter { it.matches(find) }
            if (found.isEmpty()) Empty(if (strategies.isEmpty()) "There are no strategies yet" else "Nothing matches")
            val [used, unused] = found.partition { it.inUse || it.problem != null }
            if (used.isNotEmpty()) Section("In use") { used.forEach { row(it) } }
            if (unused.isNotEmpty()) {
                Folded("Not used yet", rest || find.isNotEmpty(), { rest = it }, says = unused.size.toString(), named = true) {
                    unused.forEach { row(it) }
                }
            }
        }
    }
    addition?.let { shown ->
        AppDialog("Add a strategy", onDismiss = { addition = null }) {
            Form(
                PageAction("Add", shown.problem == null, writes = true) {
                    addition = null
                    scope.launch {
                        pages.strategies.add(shown.text)
                        changed++
                    }
                },
                { addition = null },
            ) {
                Remark(shown.problem ?: shown.says)
                Differences(shown.parts, there = "In the file")
            }
        }
    }
}

@Composable
private fun PaneScope.row(strategy: StrategyRow) {
    ListRow(
        strategy.name,
        about = listOfNotNull(strategy.says, strategy.problem).joinToString("  ·  "),
        standing = Standing.DIFFERS.takeIf { strategy.problem != null },
        note = if (strategy.update) "Update" else "",
        chosen = chosen == StrategyPageRef(strategy.name),
        onClick = { open(StrategyPageRef(strategy.name)) },
    )
}

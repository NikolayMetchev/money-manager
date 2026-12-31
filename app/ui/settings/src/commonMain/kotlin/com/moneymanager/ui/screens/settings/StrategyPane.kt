package com.moneymanager.ui.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.moneymanager.compose.filepicker.rememberFileSaver
import com.moneymanager.presenter.core.StrategyRef
import com.moneymanager.presenter.imports.SourceRef
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.Standing
import com.moneymanager.presenter.setup.ConnectionRef
import com.moneymanager.presenter.setup.SetupPages
import com.moneymanager.presenter.setup.StrategyPageRef
import com.moneymanager.ui.components.AskDialog
import com.moneymanager.ui.components.Empty
import com.moneymanager.ui.components.LinkRow
import com.moneymanager.ui.components.PageColumn
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.Remark
import com.moneymanager.ui.components.Section
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent
import kotlinx.coroutines.launch

/** One strategy: what it reads, what uses it, and editing, saving and removing it. */
@Composable
internal fun PaneScope.StrategyPane(
    pages: SetupPages,
    ref: StrategyPageRef,
) {
    val result by readCached("settings.strategies.page", pages, ref) { pages.strategies.page(ref.name) }
    var removing by remember(ref) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val saver = rememberFileSaver("application/json") {}
    ReadContent(result) { page ->
        if (page == null) {
            PageColumn {
                PageHeading(ref.name, back = back)
                Empty("There is no such strategy any more")
            }
            return@ReadContent
        }
        PageColumn {
            PageHeading(
                page.name,
                facts = listOfNotNull(page.says, "Came with the app".takeIf { page.builtIn }),
                actions = listOf(PageAction("Edit") { open(StrategyRef(page.name)) }),
                back = back,
            )
            page.problem?.let { Remark(it, standing = Standing.DIFFERS) }
            TextAction(
                PageAction("Save as a file") {
                    scope.launch { pages.strategies.export(page.name)?.let { saver.launch("${page.name}.json", it) } }
                },
            )
            if (page.files.isNotEmpty()) {
                Section("Files it read") { page.files.forEach { LinkRow(it.name, onClick = { open(SourceRef(it.id)) }) } }
            }
            if (page.connections.isNotEmpty()) {
                Section("Connections") { page.connections.forEach { LinkRow(it.name, onClick = { open(ConnectionRef(it.id)) }) } }
            }
            TextAction(PageAction("Remove", writes = true) { removing = true })
        }
        if (removing) {
            val kept =
                if (page.files.isEmpty()) {
                    "It can be added again from a file or the catalogue."
                } else {
                    "The files it has read keep it, but can't be read again until it is added back."
                }
            AskDialog(
                "Remove ${page.name}?",
                listOf(kept),
                PageAction("Remove", writes = true) {
                    removing = false
                    scope.launch {
                        pages.strategies.remove(page.name)
                        close()
                    }
                },
                PageAction("Cancel") { removing = false },
            )
        }
    }
}

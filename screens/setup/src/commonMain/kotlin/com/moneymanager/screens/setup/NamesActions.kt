package com.moneymanager.screens.setup

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.moneymanager.compose.filepicker.rememberFilePicker
import com.moneymanager.compose.filepicker.rememberFileSaver
import com.moneymanager.core.engine.NamesExport
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.setup.NAMES_FILE
import com.moneymanager.pages.setup.SetupPages
import com.moneymanager.pages.sources.ReportRef
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.parts.AskDialog
import com.moneymanager.screens.parts.TextAction
import kotlinx.coroutines.launch

/** Taking the names of people and accounts to another database, and adding them from one. */
@Composable
internal fun PaneScope.NamesActions(
    pages: SetupPages,
    outside: SetupOutside?,
) {
    var export by remember { mutableStateOf<NamesExport?>(null) }
    val scope = rememberCoroutineScope()
    val saver = rememberFileSaver("application/json") {}
    val picker =
        rememberFilePicker(listOf("application/json", "*/*")) { picked ->
            if (picked != null && outside != null) {
                outside.review { pages.names.add(picked.content) }
                open(ReportRef)
            }
        }
    TextAction(PageAction("Take names to another database") { scope.launch { export = pages.names.export() } })
    if (outside != null) TextAction(PageAction("Add names", writes = true) { picker.launch() })
    export?.let { found ->
        AskDialog(
            "Save the names?",
            listOf(
                "The file has the names of ${found.people} people and owners, and ${found.accountIdentifiers} account numbers.",
                "Keep it as you keep those.",
            ),
            PageAction("Save") {
                export = null
                saver.launch(NAMES_FILE, found.json)
            },
            PageAction("Cancel") { export = null },
        )
    }
}

package com.moneymanager.screens.strategy

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.moneymanager.compose.filepicker.rememberMultipleBinaryFilePicker
import com.moneymanager.core.strategy.SourceFile
import com.moneymanager.core.strategy.fileKindOf
import com.moneymanager.pages.frame.StrategyRef
import com.moneymanager.pages.strategy.EditorPages
import com.moneymanager.pages.strategy.strategyNameFor
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.parts.LinkRow
import com.moneymanager.screens.parts.PageColumn
import com.moneymanager.screens.parts.PageHeading
import com.moneymanager.screens.parts.Remark
import com.moneymanager.screens.parts.TextInput
import com.moneymanager.screens.parts.Words
import kotlinx.coroutines.launch

/** A file that was chosen, and the strategies that would read it with their columns allowed. */
private class Chosen(
    val file: SourceFile,
    val near: List<String>,
)

/**
 * Asks for what a new strategy starts from: a sample file of the computer, which isn't added, or an API. [starting] is told
 * the name of the strategy before its editor opens.
 */
@Composable
internal fun PaneScope.AddStrategyPane(
    pages: EditorPages,
    starting: (String) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var said by rememberSaveable { mutableStateOf("") }
    var chosen by remember { mutableStateOf<Chosen?>(null) }
    val scope = rememberCoroutineScope()

    fun start(
        called: String,
        allowColumns: Boolean = false,
        offer: (String) -> Unit,
    ) {
        starting(called)
        offer(called)
        replace(StrategyRef(called, allowColumns = allowColumns))
    }

    fun make(
        fallback: String,
        offer: (String) -> Unit,
    ) {
        val called = name.trim().ifEmpty { fallback }
        scope.launch {
            if (pages.isTaken(called)) {
                said = "There is a strategy called $called already. Give it another name."
            } else {
                start(called, offer = offer)
            }
        }
    }

    val picker =
        rememberMultipleBinaryFilePicker(listOf("*/*")) { picked ->
            val file = picked.firstOrNull()?.let { SourceFile(it.fileName, it.bytes) } ?: return@rememberMultipleBinaryFilePicker
            said = ""
            scope.launch {
                if (fileKindOf(file.name) == null) {
                    said = "The app doesn't read files called \"${file.name}\"."
                    return@launch
                }
                val near = pages.nearlyRead(file)
                if (near.isEmpty()) {
                    make(strategyNameFor(file.name)) { pages.offer(it, file) }
                } else {
                    chosen = Chosen(file, near)
                }
            }
        }
    PageColumn {
        PageHeading("Add a strategy", back = back)
        Words("A strategy says how a bank's files, or an API, are read.")
        TextInput(name, { name = it }, "Name", placeholder = "The file's name")
        chosen?.let { found ->
            found.near.forEach { near ->
                LinkRow(
                    "Allow the new columns of ${found.file.name} in $near",
                    { start(near, allowColumns = true) { pages.offer(it, found.file) } },
                    writes = true,
                )
            }
            LinkRow(
                "Make a new strategy from ${found.file.name}",
                { make(strategyNameFor(found.file.name)) { pages.offer(it, found.file) } },
                writes = true,
            )
        }
        LinkRow("Choose a file to try it on", { picker.launch() }, writes = true)
        LinkRow("Make one for an API", { make("New API") { pages.offerApi(it) } }, writes = true)
        if (said.isNotEmpty()) Remark(said)
    }
}

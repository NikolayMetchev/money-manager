package com.moneymanager.screens.sources

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import com.moneymanager.compose.filepicker.rememberFolderPicker
import com.moneymanager.compose.filepicker.rememberMultipleBinaryFilePicker
import com.moneymanager.core.queries.SourceList
import com.moneymanager.core.strategy.SourceFile
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.parts.Standing
import com.moneymanager.pages.sources.CoverageRef
import com.moneymanager.pages.sources.ReportRef
import com.moneymanager.pages.sources.RunState
import com.moneymanager.pages.sources.Runs
import com.moneymanager.pages.sources.SourcePages
import com.moneymanager.pages.sources.SourceRef
import com.moneymanager.pages.sources.sourceGroups
import com.moneymanager.pages.sources.waitingCount
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.frame.ReadContent
import com.moneymanager.screens.parts.AskDialog
import com.moneymanager.screens.parts.CredentialsPrompt
import com.moneymanager.screens.parts.Empty
import com.moneymanager.screens.parts.FilterBar
import com.moneymanager.screens.parts.Folded
import com.moneymanager.screens.parts.LinkRow
import com.moneymanager.screens.parts.ListRow
import com.moneymanager.screens.parts.Notice
import com.moneymanager.screens.parts.PageColumn
import com.moneymanager.screens.parts.PageHeading
import com.moneymanager.screens.parts.PrimaryButton
import com.moneymanager.screens.parts.Rule
import com.moneymanager.screens.parts.TextAction
import kotlinx.coroutines.launch

@Composable
internal fun PaneScope.SourceListPage(
    pages: SourcePages,
    runs: Runs,
    vault: CredentialVault,
    folders: Boolean,
) {
    val run by runs.state.collectAsState()
    var changed by rememberSaveable { mutableStateOf(0) }
    val result by read(pages, run, changed) { pages.list() }
    val scope = rememberCoroutineScope()
    val files =
        rememberMultipleBinaryFilePicker(listOf("*/*")) { picked ->
            if (picked.isNotEmpty()) {
                runs.addFiles(picked.map { SourceFile(it.fileName, it.bytes) })
                open(ReportRef)
            }
        }
    val folder =
        rememberFolderPicker { picked ->
            if (picked != null) {
                scope.launch {
                    pages.addFolder(picked.ref)
                    changed++
                }
            }
        }
    var everything by rememberSaveable { mutableStateOf(false) }
    if (everything) {
        AskDialog(
            "Download everything again?",
            listOf("It can take a long time. It finds what a provider changed long ago."),
            PageAction("Download") {
                everything = false
                runs.download(full = true)
                open(ReportRef)
            },
            PageAction("Cancel") { everything = false },
        )
    }
    CredentialsPrompt(vault)
    PageColumn {
        PageHeading("Sources", back = back)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            PrimaryButton(PageAction("Add files…") { files.launch() })
            if (folders) {
                TextAction(
                    PageAction("Look through folders") {
                        runs.lookForNew()
                        open(ReportRef)
                    },
                )
            }
            TextAction(
                PageAction("Download new") {
                    runs.download()
                    open(ReportRef)
                },
            )
            TextAction(PageAction("Download everything again…") { everything = true })
            if (folders) TextAction(PageAction("Add a folder…") { folder.launch() })
        }
        RunLine(run) { open(ReportRef) }
        LinkRow("What is covered", { open(CoverageRef) })
        ReadContent(result) { list -> Sources(list) }
    }
}

@Composable
internal fun RunLine(
    run: RunState,
    show: () -> Unit,
) {
    when (run) {
        RunState.Idle -> Unit
        is RunState.Working -> LinkRow("${run.what}…", show)
        is RunState.Shown -> LinkRow(run.view.title, show, says = run.view.verdict)
        is RunState.Message -> Notice(run.says)
    }
}

@Composable
private fun PaneScope.Sources(list: SourceList) {
    var search by rememberSaveable { mutableStateOf("") }
    var turned by rememberSaveable { mutableStateOf(emptyList<String>()) }
    if (list.sources.isEmpty() && list.waiting.isEmpty()) {
        Empty("Nothing has been added yet. Add a file that your bank gave you.")
        return
    }
    FilterBar(search, { search = it }, "Search sources")
    val waiting = waitingCount(list)
    if (waiting > 0) Notice("$waiting waiting to be added")
    for (group in sourceGroups(list, search)) {
        val open = (group.open != (group.key in turned)) || search.isNotEmpty()
        Folded(
            group.title,
            open,
            { turned = if (group.key in turned) turned - group.key else turned + group.key },
            says = "${group.lines.size + group.waiting.size}",
            named = true,
        ) {
            Column {
                for ([path, reason] in group.waiting) {
                    ListRow(path, about = reason, standing = Standing.DIFFERS)
                    Rule()
                }
                for (line in group.lines) {
                    val ref = SourceRef(line.source)
                    ListRow(
                        line.name,
                        about = line.about,
                        standing = Standing.DIFFERS.takeIf { line.wrong },
                        chosen = chosen == ref,
                        onClick = { open(ref) },
                    )
                    Rule()
                }
            }
        }
    }
}

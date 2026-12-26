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
import com.moneymanager.pages.sources.FolderRef
import com.moneymanager.pages.sources.ReportRef
import com.moneymanager.pages.sources.RunState
import com.moneymanager.pages.sources.Runs
import com.moneymanager.pages.sources.SourceFilter
import com.moneymanager.pages.sources.SourcePages
import com.moneymanager.pages.sources.SourceRef
import com.moneymanager.pages.sources.chosenSources
import com.moneymanager.pages.sources.sourceGroups
import com.moneymanager.pages.sources.waitingCount
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.frame.ReadContent
import com.moneymanager.screens.parts.AskDialog
import com.moneymanager.screens.parts.CredentialsPrompt
import com.moneymanager.screens.parts.DownloadNotice
import com.moneymanager.screens.parts.Empty
import com.moneymanager.screens.parts.Folded
import com.moneymanager.screens.parts.LinkRow
import com.moneymanager.screens.parts.ListRow
import com.moneymanager.screens.parts.Notice
import com.moneymanager.screens.parts.PageColumn
import com.moneymanager.screens.parts.PageHeading
import com.moneymanager.screens.parts.PrimaryButton
import com.moneymanager.screens.parts.Rule
import com.moneymanager.screens.parts.TextAction
import com.moneymanager.screens.parts.Theme
import com.moneymanager.screens.parts.Words
import kotlinx.coroutines.launch

@Composable
internal fun PaneScope.SourceListPage(
    pages: SourcePages,
    runs: Runs,
    vault: CredentialVault,
    folders: Boolean,
    filter: SourceFilter,
    onFilter: (SourceFilter) -> Unit,
) {
    val run by runs.state.collectAsState()
    var changed by rememberSaveable { mutableStateOf(0) }
    val result by read(pages, run, changed) {
        val list = pages.list()
        list to pages.nowRead(list)
    }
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
                    pages.folders.addLocal(picked.ref, picked.displayName)
                    changed++
                }
            }
        }
    var onDrive by rememberSaveable { mutableStateOf(false) }
    if (onDrive) {
        DriveFolderDialog(pages, "Which folder of Google Drive?", { onDrive = false }) { chosen ->
            onDrive = false
            scope.launch {
                pages.folders.addDrive(chosen)
                changed++
            }
        }
    }
    var everything by rememberSaveable { mutableStateOf(false) }
    if (everything) {
        AskDialog(
            "Download everything again?",
            listOf("It can take a long time. It finds what a provider changed long ago."),
            PageAction("Download", writes = true) {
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
            PrimaryButton(PageAction("Add files…", writes = true) { files.launch() })
            if (folders) {
                TextAction(
                    PageAction("Look through folders", writes = true) {
                        runs.lookForNew()
                        open(ReportRef)
                    },
                )
            }
            TextAction(
                PageAction("Download new", writes = true) {
                    runs.download()
                    open(ReportRef)
                },
            )
            TextAction(PageAction("Download everything again…", writes = true) { everything = true })
            if (folders) TextAction(PageAction("Add a folder…", writes = true) { folder.launch() })
            if (pages.folders.drive) TextAction(PageAction("Add a Google Drive folder…", writes = true) { onDrive = true })
        }
        DownloadNotice()
        RunLine(run) { open(ReportRef) }
        LinkRow("What is covered", { open(CoverageRef) })
        ReadContent(result) { [list, readable] ->
            for (now in readable) {
                LinkRow(
                    now.says,
                    {
                        runs.readAgain(now.sources)
                        open(ReportRef)
                    },
                    writes = true,
                )
            }
            Sources(pages, list, runs, filter.stillIn(list), onFilter)
        }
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
private fun PaneScope.Sources(
    pages: SourcePages,
    list: SourceList,
    runs: Runs,
    filter: SourceFilter,
    onFilter: (SourceFilter) -> Unit,
) {
    var search by rememberSaveable { mutableStateOf("") }
    var turned by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var ticked by rememberSaveable { mutableStateOf(emptyList<Long>()) }
    if (list.sources.isEmpty() && list.waiting.isEmpty() && list.folders.isEmpty()) {
        Empty("Nothing has been added yet. Add a file that your bank gave you.")
        return
    }
    SourceFilterBar(list, search, { search = it }, filter, onFilter)
    val waiting = waitingCount(list)
    if (waiting > 0) Notice("$waiting waiting to be added")
    val groups = sourceGroups(list, search, filter)
    val shown = groups.flatMap { group -> group.lines.map { it.source } }
    if (choosing) {
        Chosen(pages, list, runs, shown, ticked, { ticked = it }) {
            choosing = false
            ticked = emptyList()
        }
    } else if (shown.isNotEmpty()) {
        TextAction(PageAction("Choose several") { choosing = true })
    }
    if (groups.isEmpty()) Empty("No source is like that")
    for (group in groups) {
        val open = (group.open != (group.key in turned)) || search.isNotEmpty() || filter != SourceFilter()
        Folded(
            group.title,
            open,
            { turned = if (group.key in turned) turned - group.key else turned + group.key },
            says = group.count,
            named = true,
        ) {
            Column {
                if (group.standing.isNotEmpty()) Words(group.standing, style = Theme.type.small, color = Theme.colours.quiet)
                group.folder?.let { folder -> LinkRow("The folder", { open(FolderRef(folder)) }) }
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
                        chosen = !choosing && chosen == ref,
                        ticked = (line.source in ticked).takeIf { choosing },
                        onClick = {
                            if (choosing) {
                                ticked = if (line.source in ticked) ticked - line.source else ticked + line.source
                            } else {
                                open(ref)
                            }
                        },
                    )
                    Rule()
                }
            }
        }
    }
}

/** What can be done with the sources that are ticked. */
@Composable
private fun PaneScope.Chosen(
    pages: SourcePages,
    list: SourceList,
    runs: Runs,
    shown: List<Long>,
    ticked: List<Long>,
    tick: (List<Long>) -> Unit,
    done: () -> Unit,
) {
    val chosen = chosenSources(list, ticked.toSet())
    val export = rememberExport(pages)

    fun act(start: () -> Unit) {
        start()
        done()
        open(ReportRef)
    }
    Words("${chosen.count} chosen", style = Theme.type.heading)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TextAction(PageAction("All that are shown") { tick((ticked + shown).distinct()) })
        TextAction(PageAction("Read again", chosen.readAgain.isNotEmpty(), writes = true) { act { runs.readAgain(chosen.readAgain) } })
        TextAction(PageAction("Remove…", chosen.remove.isNotEmpty(), writes = true) { act { runs.remove(chosen.remove) } })
        TextAction(PageAction("Restore…", chosen.restore.isNotEmpty(), writes = true) { act { runs.restore(chosen.restore) } })
        TextAction(PageAction("Export", chosen.export.isNotEmpty()) { export(chosen.export) })
        TextAction(PageAction("Done", run = done))
    }
}

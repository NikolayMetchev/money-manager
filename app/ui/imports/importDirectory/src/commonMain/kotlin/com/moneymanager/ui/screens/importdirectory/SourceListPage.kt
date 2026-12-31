package com.moneymanager.ui.screens.importdirectory

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import com.moneymanager.compose.filepicker.rememberFolderPicker
import com.moneymanager.compose.filepicker.rememberMultipleBinaryFilePicker
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.presenter.imports.CoverageRef
import com.moneymanager.presenter.imports.FolderRef
import com.moneymanager.presenter.imports.ReportKind
import com.moneymanager.presenter.imports.ReportRef
import com.moneymanager.presenter.imports.RunState
import com.moneymanager.presenter.imports.Runs
import com.moneymanager.presenter.imports.SourceFilter
import com.moneymanager.presenter.imports.SourcePages
import com.moneymanager.presenter.imports.SourceRef
import com.moneymanager.presenter.imports.chosenSources
import com.moneymanager.presenter.imports.sourceGroups
import com.moneymanager.presenter.imports.waitingCount
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.Standing
import com.moneymanager.query.SourceList
import com.moneymanager.ui.components.AddDriveFolderAction
import com.moneymanager.ui.components.AskDialog
import com.moneymanager.ui.components.CredentialsPrompt
import com.moneymanager.ui.components.DownloadNotice
import com.moneymanager.ui.components.Empty
import com.moneymanager.ui.components.Folded
import com.moneymanager.ui.components.LinkRow
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.Notice
import com.moneymanager.ui.components.PageColumn
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.PrimaryButton
import com.moneymanager.ui.components.Rule
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.components.WorkingOut
import com.moneymanager.ui.foundation.PageRead
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent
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
    // A strategy change can affect readability even when the source list compares equal.
    val result by readCached("sources.list", pages, run.readKey, changed) { pages.list() to Any() }
    val scope = rememberCoroutineScope()
    val files =
        rememberMultipleBinaryFilePicker(listOf("*/*")) { picked ->
            if (picked.isNotEmpty()) {
                runs.addFiles(picked.map { SourceFile(it.location, it.bytes) })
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
            AddDriveFolderAction(pages.folders) { changed++ }
        }
        CredentialsPrompt(vault)
        DownloadNotice()
        RunLine(run) { open(ReportRef) }
        LinkRow("What is covered", { open(CoverageRef) })
        ReadContent(result) { [list, loaded] ->
            key(loaded) {
                val readable by readCached("sources.nowRead", pages, loaded) { pages.nowRead(list) }
                if (readable != PageRead.Waiting) {
                    ReadContent(readable) { suggestions ->
                        for (now in suggestions) {
                            LinkRow(
                                now.says,
                                {
                                    runs.readAgain(now.sources)
                                    open(ReportRef)
                                },
                                writes = true,
                            )
                        }
                    }
                }
            }
            Sources(pages, list, runs, filter.stillIn(list), onFilter)
        }
    }
}

/**
 * The way to the report of the run, and how far it has got. The link keeps its place and stays one row as the run ends,
 * so that a press which began while it went on still opens the report.
 */
@Composable
internal fun RunLine(
    run: RunState,
    show: () -> Unit,
) {
    val link =
        when (run) {
            is RunState.Working -> ReportKind.ADDING.before to ""
            is RunState.Shown -> run.view.title to run.view.verdict
            RunState.Idle, is RunState.Message -> null
        }
    if (link != null) {
        val [title, says] = link
        LinkRow(title, show, says = says)
    }
    if (run is RunState.Working) {
        val detail = run.detail.takeUnless { it.isEmpty() || it == run.what }
        WorkingOut(what = listOfNotNull(run.what, detail).joinToString(": "), done = run.done, stop = run.stop)
    }
    if (run is RunState.Message) Notice(run.says)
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

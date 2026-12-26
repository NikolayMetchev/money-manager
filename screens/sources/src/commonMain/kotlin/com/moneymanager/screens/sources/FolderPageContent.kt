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
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.parts.Standing
import com.moneymanager.pages.parts.matchesQuery
import com.moneymanager.pages.sources.FolderPage
import com.moneymanager.pages.sources.FolderPlace
import com.moneymanager.pages.sources.FolderRef
import com.moneymanager.pages.sources.ReportRef
import com.moneymanager.pages.sources.Runs
import com.moneymanager.pages.sources.SourcePages
import com.moneymanager.pages.sources.SourceRef
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.frame.ReadContent
import com.moneymanager.screens.parts.AskDialog
import com.moneymanager.screens.parts.Empty
import com.moneymanager.screens.parts.Folded
import com.moneymanager.screens.parts.ListRow
import com.moneymanager.screens.parts.PageColumn
import com.moneymanager.screens.parts.PageHeading
import com.moneymanager.screens.parts.PickerButton
import com.moneymanager.screens.parts.PickerRow
import com.moneymanager.screens.parts.PickerRows
import com.moneymanager.screens.parts.PrimaryButton
import com.moneymanager.screens.parts.Rule
import com.moneymanager.screens.parts.TextAction
import com.moneymanager.screens.parts.Theme
import com.moneymanager.screens.parts.TickBox
import com.moneymanager.screens.parts.Words
import kotlinx.coroutines.launch

/** The page of a folder that is looked through: what is in it, and its settings. */
@Composable
internal fun PaneScope.FolderPageContent(
    pages: SourcePages,
    runs: Runs,
    ref: FolderRef,
) {
    val run by runs.state.collectAsState()
    val result by read(pages, ref, run) { pages.folders.folder(ref.folder) }
    PageColumn {
        ReadContent(result) { folder ->
            if (folder == null) {
                PageHeading("Folder", back = back)
                Empty("It isn't there any more.")
                return@ReadContent
            }
            PageHeading(folder.name, back = back)
            Words(folder.about, style = Theme.type.small, color = Theme.colours.quiet)
            if (folder.canLook) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    PrimaryButton(
                        PageAction("Look for new files", writes = true) {
                            runs.lookForNew(setOf(folder.id))
                            open(ReportRef)
                        },
                    )
                    TextAction(
                        PageAction("Download again", writes = true) {
                            runs.downloadAgain(folder.id)
                            open(ReportRef)
                        },
                    )
                }
            }
            RunLine(run) { open(ReportRef) }
            NotAdded(pages, runs, folder)
            Files(folder)
            LeftOut(pages, folder)
            Settings(pages, folder)
        }
    }
}

@Composable
private fun PaneScope.NotAdded(
    pages: SourcePages,
    runs: Runs,
    folder: FolderPage,
) {
    if (folder.notAdded.isEmpty()) return
    val scope = rememberCoroutineScope()
    Words("New", style = Theme.type.heading)
    for (line in folder.notAdded) {
        ListRow(line.path, about = line.reason, standing = Standing.DIFFERS)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (folder.canLook) {
                TextAction(
                    PageAction("Try again", writes = true) {
                        runs.lookForNew(setOf(folder.id), setOf(line.path))
                        open(ReportRef)
                    },
                )
            }
            TextAction(PageAction("Leave it out", writes = true) { scope.launch { pages.folders.leaveOut(folder.id, line.path) } })
        }
        Rule()
    }
}

@Composable
private fun PaneScope.Files(folder: FolderPage) {
    var open by rememberSaveable { mutableStateOf(false) }
    Folded("Files", open, { open = it }, says = "${folder.files.size}") {
        Column {
            for (file in folder.files) {
                val ref = SourceRef(file.source)
                ListRow(file.path, about = file.about, chosen = chosen == ref, onClick = { open(ref) })
                Rule()
            }
        }
    }
}

/** What is left out, and the folders inside that can be. */
@Composable
private fun LeftOut(
    pages: SourcePages,
    folder: FolderPage,
) {
    val scope = rememberCoroutineScope()
    var open by rememberSaveable { mutableStateOf(true) }
    var inside by rememberSaveable { mutableStateOf(false) }
    if (folder.leftOut.isNotEmpty()) {
        Folded("Left out", open, { open = it }, says = "${folder.leftOut.size}") {
            Column {
                for (path in folder.leftOut) {
                    ListRow(path)
                    TextAction(PageAction("Include it", writes = true) { scope.launch { pages.folders.include(folder.id, path) } })
                    Rule()
                }
            }
        }
    }
    val others = folder.inside.filterNot { it in folder.leftOut }
    if (others.isEmpty()) return
    Folded("Folders inside", inside, { inside = it }, says = "${others.size}") {
        Column {
            for (path in others) {
                ListRow("$path/")
                TextAction(PageAction("Leave it out", writes = true) { scope.launch { pages.folders.leaveOut(folder.id, path) } })
                Rule()
            }
        }
    }
}

@Composable
private fun PaneScope.Settings(
    pages: SourcePages,
    folder: FolderPage,
) {
    val scope = rememberCoroutineScope()
    for (line in folder.accounts) {
        Words(line.label, style = Theme.type.small, color = Theme.colours.quiet)
        PickerButton(
            line.says,
            { query ->
                val none =
                    PickerRow(if (line.path.isEmpty()) "The account they name" else "As above", marked = line.account == null) {
                        scope.launch { pages.folders.setAccount(folder.id, line.path, null) }
                    }
                PickerRows(
                    folder.choices.filter { matchesQuery(query, it.second) }.map { [id, name] ->
                        PickerRow(name, marked = id == line.account) {
                            scope.launch { pages.folders.setAccount(folder.id, line.path, id) }
                        }
                    },
                    pinned = listOf(none),
                )
            },
            writes = true,
        )
    }
    TickBox(
        "Add without asking",
        folder.unasked,
        { scope.launch { pages.folders.setUnasked(folder.id, it) } },
        writes = true,
    )
    Move(pages, folder)
    var removing by rememberSaveable { mutableStateOf(false) }
    TextAction(PageAction("Remove…", writes = true) { removing = true })
    if (removing) {
        AskDialog(
            "Stop looking in ${folder.name}?",
            listOf("What came from it stays. Only the folder and what was known about its files go."),
            PageAction("Remove", writes = true) {
                removing = false
                scope.launch {
                    pages.folders.remove(folder.id)
                    close()
                }
            },
            PageAction("Cancel") { removing = false },
        )
    }
}

/** Says where the folder is now. */
@Composable
private fun Move(
    pages: SourcePages,
    folder: FolderPage,
) {
    val scope = rememberCoroutineScope()
    // The place chosen and how many of the files are there, until a person agrees.
    var chosen by rememberSaveable { mutableStateOf("") }
    var says by rememberSaveable { mutableStateOf("") }
    var browsing by rememberSaveable { mutableStateOf(false) }
    var unreadable by rememberSaveable { mutableStateOf(false) }

    fun consider(place: String) {
        scope.launch {
            val found = runCatchingCancellable { pages.folders.relocation(folder.id, place) }.getOrNull()
            unreadable = found == null
            if (found != null) {
                says = found.says
                chosen = place
            }
        }
    }
    val picker = rememberFolderPicker { picked -> if (picked != null) consider(picked.ref) }
    when (folder.place) {
        FolderPlace.HERE -> {
            TextAction(PageAction("It is somewhere else now…", writes = true) { picker.launch() })
        }

        FolderPlace.ELSEWHERE -> {
            TextAction(PageAction("It is on this device now…", writes = true) { picker.launch() })
        }

        FolderPlace.DRIVE -> {
            if (pages.folders.drive) {
                TextAction(PageAction("It is another Drive folder now…", writes = true) { browsing = true })
            }
        }
    }
    if (unreadable) Words("That folder can't be read.", style = Theme.type.small, color = Theme.colours.quiet)
    if (browsing) {
        DriveFolderDialog(pages, "Which folder is it?", { browsing = false }) {
            browsing = false
            consider(it.id)
        }
    }
    if (chosen.isNotEmpty()) {
        AskDialog(
            "Is it here?",
            listOf(says, "With few or none, it is probably the wrong folder."),
            PageAction("It is here", writes = true) {
                val place = chosen
                chosen = ""
                scope.launch { pages.folders.move(folder.id, place) }
            },
            PageAction("Cancel") { chosen = "" },
        )
    }
}

package com.moneymanager.tui

import androidx.compose.runtime.Composable
import com.jakewharton.mosaic.layout.KeyEvent
import com.moneymanager.files.expandTilde
import com.moneymanager.presenter.imports.DRIVE_ROOTS
import com.moneymanager.presenter.imports.DriveChoice
import com.moneymanager.presenter.imports.FolderPage
import com.moneymanager.presenter.imports.FolderPlace
import com.moneymanager.presenter.imports.SourceRef
import com.moneymanager.presenter.imports.drivePath
import com.moneymanager.presenter.parts.Standing

internal val FOLDER_KEYS =
    listOf(
        KeyBinding("n", "Look for new files"),
        KeyBinding("a", "Download every file again"),
        KeyBinding("r", "Try the files that can't be read again"),
        KeyBinding("l", "Leave a file or a folder out"),
        KeyBinding("i", "Include what was left out"),
        KeyBinding("c", "Choose the account of files"),
        KeyBinding("u", "Add without asking, or ask"),
        KeyBinding("m", "Say where it is now"),
        KeyBinding("x", "Stop looking in it"),
        KeyBinding("Esc", "Back"),
    )

private const val CHOOSE = -1
private const val UP = -2

/** Browses Google Drive a level at a time, until a folder is chosen. */
internal fun PlaceScope.browseDrive(
    title: String,
    path: List<DriveChoice> = emptyList(),
    chosen: suspend (DriveChoice) -> Unit,
): Unit =
    act {
        val current = path.lastOrNull()
        val inside = if (current == null) DRIVE_ROOTS else pages.sources.folders.driveFolders(current.id)
        // What is shared with a person is no folder itself.
        val choosable = current != null && current.id != DRIVE_ROOTS.last().id
        val items =
            buildList {
                if (choosable) add(CHOOSE to "Choose ${current.name}")
                inside.forEachIndexed { index, folder -> add(index to "${folder.name}/") }
                if (current != null) add(UP to "Up")
            }
        val heading = if (current == null) title else "$title (${drivePath(path)})"
        session.pick(heading, items, emptySet(), single = true) { picked ->
            when (val index = picked.singleOrNull()) {
                null -> Unit
                CHOOSE -> current?.let { act { chosen(it.copy(name = drivePath(path))) } }
                UP -> browseDrive(title, path.dropLast(1), chosen)
                else -> browseDrive(title, path + inside[index], chosen)
            }
        }
    }

@Composable
internal fun FolderPlacePage(
    scope: PlaceScope,
    folder: Long,
) {
    val pages = scope.pages
    val cursor = scope.session.sourcePageCursors.getOrPut(-folder) { Cursor() }
    val read = read(pages.ledger, folder) { pages.sources.folders.folder(folder) }
    val page = read.value
    val width = scope.width
    val lines =
        if (page == null) {
            if (read.done && read.failure == null) listOf(note("It isn't there any more.")) else waitingLines(read)
        } else {
            folderLines(scope, page, width)
        }
    val header =
        listOfNotNull(
            page?.let { heading(it.name) },
            note("n look · a download again · l leave out · c account · u without asking · m moved · x remove").takeUnless { scope.locked },
        )

    fun keys(event: KeyEvent): Boolean {
        val current = page ?: return false
        val runs = pages.runs
        val folders = pages.sources.folders
        // What these keys do saves, so none of them is offered while the database is locked.
        if (scope.locked && event.key in setOf("n", "a", "r", "l", "i", "c", "u", "m", "x")) return true
        when (event.key) {
            "n", "a", "r" -> {
                if (!current.canLook) return false
                when (event.key) {
                    "n" -> runs.lookForNew(setOf(current.id))
                    "a" -> runs.downloadAgain(current.id)
                    else -> runs.lookForNew(setOf(current.id), current.notAdded.map { it.path }.toSet())
                }
                // What it does is shown as a report, on the place itself.
                scope.session.goTo(scope.session.place)
            }

            "l" -> {
                val items = current.notAdded.map { it.path } + current.inside.filterNot { it in current.leftOut }
                if (items.isEmpty()) return false
                scope.session.pick("Leave out", items.map { it to it }, emptySet()) { picked ->
                    scope.act { picked.forEach { folders.leaveOut(current.id, it) } }
                }
            }

            "i" -> {
                if (current.leftOut.isEmpty()) return false
                scope.session.pick("Include again", current.leftOut.map { it to it }, emptySet()) { picked ->
                    scope.act { picked.forEach { folders.include(current.id, it) } }
                }
            }

            "c" -> {
                chooseAccount(scope, current)
            }

            "u" -> {
                scope.act { folders.setUnasked(current.id, !current.unasked) }
            }

            "m" -> {
                move(scope, current)
            }

            "x" -> {
                scope.act {
                    if (scope.prompter.confirm("Stop looking in ${current.name}? What came from it stays.", false)) {
                        folders.remove(current.id)
                        scope.session.back()
                    }
                }
            }

            else -> {
                return false
            }
        }
        return true
    }

    Page(header, lines, cursor, width, scope.height, ::keys)
}

private fun folderLines(
    scope: PlaceScope,
    page: FolderPage,
    width: Int,
): List<Line> =
    buildList {
        add(note(page.about))
        add(note(if (page.unasked) "Its new files are added without asking" else "It asks before adding"))
        page.accounts.forEach { add(note("${it.label}: ${it.says}")) }
        if (page.notAdded.isNotEmpty()) add(heading("New"))
        page.notAdded.forEach {
            add(Line("  ${it.path}: ${it.reason}", key = "new ${it.path}", color = standingColor(Standing.DIFFERS)))
        }
        if (page.files.isNotEmpty()) add(heading("Files"))
        page.files.forEach { file ->
            add(
                Line(
                    columns("  ${file.path}", file.about, width),
                    key = "file ${file.path}",
                    open = { scope.session.open(SourceRef(file.source)) },
                ),
            )
        }
        if (page.leftOut.isNotEmpty()) add(heading("Left out"))
        page.leftOut.forEach { add(Line("  $it", key = "out $it")) }
    }

private fun chooseAccount(
    scope: PlaceScope,
    page: FolderPage,
) {
    val folders = scope.pages.sources.folders
    val paths = page.accounts.map { it.path to "${it.label} ${it.says}" }
    scope.session.pick("Which files", paths, emptySet(), single = true) { picked ->
        val path = picked.singleOrNull() ?: return@pick
        scope.act {
            val none = NO_ACCOUNT to if (path.isEmpty()) "The account they name" else "As above"
            scope.session.pick("Files are for", listOf(none) + page.choices, emptySet(), single = true) { chosen ->
                val account = chosen.singleOrNull() ?: return@pick
                scope.act { folders.setAccount(page.id, path, account.takeIf { it != NO_ACCOUNT }) }
            }
        }
    }
}

private const val NO_ACCOUNT = 0L

private fun move(
    scope: PlaceScope,
    page: FolderPage,
) {
    val folders = scope.pages.sources.folders

    suspend fun confirmed(place: String): Boolean {
        val says = folders.relocation(page.id, place).says
        return scope.prompter.confirm("$says. Is it here?", false)
    }
    if (page.place == FolderPlace.DRIVE) {
        if (folders.drive) {
            scope.browseDrive("Which folder is it?") { if (confirmed(it.id)) folders.moveDrive(page.id, it) }
        }
    } else {
        scope.ask("Path of the folder now") { typed ->
            val path = expandTilde(typed.trim())
            if (typed.isNotBlank() && confirmed(path)) folders.move(page.id, path)
        }
    }
}

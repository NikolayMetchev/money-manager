package com.moneymanager.tui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.jakewharton.mosaic.layout.KeyEvent
import com.jakewharton.mosaic.layout.onKeyEvent
import com.jakewharton.mosaic.layout.size
import com.jakewharton.mosaic.modifier.Modifier
import com.jakewharton.mosaic.ui.Box
import com.jakewharton.mosaic.ui.Color
import com.jakewharton.mosaic.ui.Column
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.files.absolutePath
import com.moneymanager.files.expandTilde
import com.moneymanager.files.freeName
import com.moneymanager.files.isRegularFile
import com.moneymanager.files.readBytes
import com.moneymanager.files.writeAtomically
import com.moneymanager.presenter.core.TypePayRef
import com.moneymanager.presenter.imports.ExportedSource
import com.moneymanager.presenter.imports.FolderRef
import com.moneymanager.presenter.imports.RunState
import com.moneymanager.presenter.imports.SourcePage
import com.moneymanager.presenter.imports.SourceRef
import com.moneymanager.presenter.imports.sourceGroups
import com.moneymanager.presenter.imports.waitingCount
import com.moneymanager.presenter.parts.Standing
import com.moneymanager.query.SourceKind
import com.moneymanager.query.SourceState
import com.moneymanager.tasks.TaskStatus
import com.moneymanager.terminal.TaskProgressView
import kotlinx.io.files.Path

internal val SOURCES_KEYS =
    listOf(
        KeyBinding("n", "Look for new files in the folders"),
        KeyBinding("d", "Download from the connections"),
        KeyBinding("a", "Add a file by its path"),
        KeyBinding("f", "Add a folder to import from"),
        KeyBinding("g", "Add a folder of Google Drive"),
        KeyBinding("/", "Find a source"),
        KeyBinding("Enter", "Open the source"),
    )

/** What can be saved as a file. */
private val EXPORTED = setOf(SourceKind.FILE, SourceKind.DOWNLOAD)

/** Asks for a folder and saves the source there. */
private fun askExport(
    scope: PlaceScope,
    source: Long,
) {
    scope.ask("Folder to save it in") { typed ->
        if (typed.isNotBlank()) save(scope.pages.sources.exported(listOf(source)), Path(expandTilde(typed.trim())))
    }
}

/** Writes each of [sources] into [folder], in no file's place. */
private fun save(
    sources: List<ExportedSource>,
    folder: Path,
) = sources.forEach { source ->
    val name = freeName(source.name) { isRegularFile(Path(folder, it)) }
    writeAtomically(Path(folder, name), source.bytes)
}

internal val SOURCE_KEYS =
    listOf(
        KeyBinding("r", "Read it again, or add it"),
        KeyBinding("x", "Remove it, or leave it out"),
        KeyBinding("s", "Read it as a strategy"),
        KeyBinding("t", "Type what a PDF says"),
        KeyBinding("p", "Type it as a payslip or P60"),
        KeyBinding("e", "Export it to a folder"),
        KeyBinding("Esc", "Back"),
    )

@Composable
internal fun SourcesPlace(scope: PlaceScope) {
    val state = scope.session.sourcesState
    val runs = scope.pages.runs
    val run by runs.state.collectAsState()
    when (val current = run) {
        RunState.Idle -> {
            SourceList(scope, state)
        }

        is RunState.Working -> {
            Working(scope, current)
        }

        is RunState.Shown -> {
            ReportPage(scope, current.view, state.report)
        }

        is RunState.Message -> {
            val lines = wrap(current.says, scope.width).map { Line(it) }
            Page(
                listOf(heading(if (current.failed) "It didn't work" else "Done")),
                lines + note("Esc to go back"),
                state.report,
                scope.width,
                scope.height,
            ) {
                if (it.key == "Escape" || it.key == "Enter") {
                    runs.dismiss()
                    true
                } else {
                    false
                }
            }
        }
    }
}

@Composable
private fun SourceList(
    scope: PlaceScope,
    state: SourcesState,
) {
    val pages = scope.pages
    val width = scope.width
    val read =
        read(pages.ledger) {
            val list = pages.sources.list()
            list to pages.sources.nowRead(list)
        }
    val list = read.value?.first
    val readable = read.value?.second.orEmpty()
    val lines =
        if (list == null) {
            waitingLines(read)
        } else {
            buildList {
                readable.forEach { now ->
                    add(
                        scope.saves(
                            Line(now.says, key = "read ${now.strategy}", open = { pages.runs.readAgain(now.sources) }),
                        ),
                    )
                }
                for (group in sourceGroups(list, state.query)) {
                    val title =
                        heading(
                            columns(group.title, listOf(group.count, group.standing).filter(String::isNotEmpty).joinToString(" · "), width),
                        )
                    add(
                        group.folder?.let { folder ->
                            title.copy(key = "folder $folder", open = { scope.session.open(FolderRef(folder)) })
                        } ?: title,
                    )
                    group.lines.forEach { source ->
                        add(
                            Line(
                                columns("  ${source.name}", source.about, width),
                                key = source.source,
                                color = if (source.wrong) standingColor(Standing.UNEXPLAINED) else Color.Unspecified,
                                open = { scope.session.open(SourceRef(source.source)) },
                            ),
                        )
                    }
                    group.waiting.forEach { [path, reason] -> add(Line("  $path: $reason", key = "waiting $path")) }
                }
                if (isEmpty()) add(note("No sources. a adds a file, f a folder."))
            }
        }
    val waiting = list?.let(::waitingCount) ?: 0
    val header =
        listOf(
            heading(
                columns(
                    "Sources",
                    state.query
                        .takeIf { it.isNotEmpty() }
                        ?.let { "find '$it'" }
                        .orEmpty(),
                    width,
                ),
            ),
        )

    fun keys(event: KeyEvent): Boolean {
        val runs = pages.runs
        // What these keys do saves, so none of them is offered while the database is locked.
        if (scope.locked && event.key in setOf("n", "d", "a", "f", "g")) return true
        when (event.key) {
            "n" -> {
                runs.lookForNew()
            }

            "d" -> {
                runs.download()
            }

            "a" -> {
                scope.ask("Path of the file to add") { typed ->
                    val path = Path(expandTilde(typed.trim()))
                    if (typed.isNotBlank()) runs.addFiles(listOf(SourceFile(absolutePath(path).toString(), readBytes(path))))
                }
            }

            "f" -> {
                scope.ask("Path of the folder to import from") { typed ->
                    if (typed.isNotBlank()) {
                        pages.sources.folders.addLocal(expandTilde(typed.trim()))
                        runs.lookForNew()
                    }
                }
            }

            "g" -> {
                if (!pages.sources.folders.drive) return false
                scope.browseDrive("Folder of Google Drive to import from") {
                    pages.sources.folders.addDrive(it)
                    runs.lookForNew()
                }
            }

            "/" -> {
                scope.ask("Find a source", state.query) { state.query = it }
            }

            "x" -> {
                state.query = ""
            }

            else -> {
                return false
            }
        }
        return true
    }

    val footer = if (waiting > 0) listOf(note("$waiting not added yet")) else emptyList()
    Page(header + footer, lines, state.cursor, width, scope.height, ::keys)
}

@Composable
private fun Working(
    scope: PlaceScope,
    working: RunState.Working,
) {
    val tasks by scope.session.tasks.tasks
        .collectAsState()
    Box(
        modifier =
            Modifier.size(scope.width, scope.height).onKeyEvent {
                if (it.key == "s") {
                    working.stop.run()
                    true
                } else {
                    false
                }
            },
    ) {
        Column {
            Lines(listOf(heading(working.what), note("s to stop")), Cursor(), scope.width, 2)
            TaskProgressView(tasks.filter { it.status == TaskStatus.RUNNING }, scope.width)
        }
    }
}

@Composable
internal fun SourcePlace(
    scope: PlaceScope,
    source: Long,
) {
    val pages = scope.pages
    if (scope.session.sourcesState.typing == source) {
        TypingPlace(scope, source)
        return
    }
    val cursor = scope.session.sourcePageCursors.getOrPut(source) { Cursor() }
    val read = read(pages.ledger, source) { pages.sources.source(source) }
    val page = read.value
    val width = scope.width
    val lines =
        if (page == null) {
            if (read.done && read.failure == null) listOf(note("It isn't there any more.")) else waitingLines(read)
        } else {
            buildList {
                page.facts.forEach { add(note(it)) }
                add(heading(page.answer))
                page.verdict.forEach {
                    add(Line(it.says, color = standingColor(it.standing)))
                    if (it.reason.isNotEmpty()) add(note("  ${it.reason}"))
                }
                page.unread?.near?.forEach { add(Line("  ${it.strategy}: ${it.says}")) }
                if (page.history.isNotEmpty()) add(heading("History"))
                page.history.forEach { add(Line(it.says, key = "change ${it.change}")) }
            }
        }
    val waiting = page?.overview?.source?.state == SourceState.NOT_ADDED
    val changes =
        listOfNotNull(
            if (!waiting) "r read again" else "r add it".takeIf { page.unread?.fits != false },
            "s read it as".takeIf { page?.unread?.readAs?.isNotEmpty() == true },
            if (waiting) "x leave it out" else "x remove",
            "t type what it says".takeIf { page?.pdf == true },
            "p type it as a payslip or P60".takeIf { page?.typedAsPay == true },
        )
    val offers =
        listOfNotNull(
            *changes.takeUnless { scope.locked }.orEmpty().toTypedArray(),
            "e export".takeIf { page?.overview?.source?.kind in EXPORTED },
        )
    val header = listOfNotNull(page?.let { heading(it.overview.source.displayName) }, note(offers.joinToString(" · ")))

    fun keys(event: KeyEvent): Boolean {
        val current = page ?: return false
        val runs = pages.runs
        val key = current.overview.source.key
        if (scope.locked && event.key in setOf("r", "s", "x", "t", "p")) return true
        when (event.key) {
            "r" -> {
                runs.readAgain(setOf(key))
            }

            "s" -> {
                val strategies = current.unread?.readAs.orEmpty()
                if (strategies.isEmpty()) return false
                scope.session.pick("Read it as", strategies.indices.map { it to strategies[it] }, emptySet(), single = true) {
                    it.singleOrNull()?.let { picked ->
                        runs.readAs(source, strategies[picked])
                        scope.session.goTo(scope.session.place)
                    }
                }
                return true
            }

            "x" -> {
                if (waiting) runs.leaveOutFile(key) else runs.remove(setOf(key))
            }

            "t", "p" -> {
                return scope.typeFrom(source, current, event.key)
            }

            else -> {
                // Exporting changes nothing, so no report follows it.
                val exports = event.key == "e" && current.overview.source.kind in EXPORTED
                if (exports) askExport(scope, source)
                return exports
            }
        }
        // What it does is shown as a report, on the place itself.
        scope.session.goTo(scope.session.place)
        return true
    }

    Page(header, lines, cursor, width, scope.height, ::keys)
}

/** The keys that type what a PDF says: into its payments, or into a payslip or P60. */
private fun PlaceScope.typeFrom(
    source: Long,
    page: SourcePage,
    key: String,
): Boolean {
    val typing = key == "t" && page.pdf
    val asPay = key == "p" && page.typedAsPay
    if (typing) session.sourcesState.typing = source
    if (asPay) session.open(TypePayRef(source))
    return typing || asPay
}

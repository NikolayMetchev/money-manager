package com.moneymanager.screens.strategy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.compose.filepicker.rememberMultipleBinaryFilePicker
import com.moneymanager.pages.frame.StrategyRef
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.setup.ConnectionRef
import com.moneymanager.pages.strategy.EditorSession
import com.moneymanager.pages.strategy.EditorState
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.parts.Choices
import com.moneymanager.screens.parts.Empty
import com.moneymanager.screens.parts.Loading
import com.moneymanager.screens.parts.NameDialog
import com.moneymanager.screens.parts.Notice
import com.moneymanager.screens.parts.PageColumn
import com.moneymanager.screens.parts.PageHeading
import com.moneymanager.screens.parts.PickerButton
import com.moneymanager.screens.parts.PickerRow
import com.moneymanager.screens.parts.PickerRows
import com.moneymanager.screens.parts.PrimaryButton
import com.moneymanager.screens.parts.Rule
import com.moneymanager.screens.parts.TextAction
import com.moneymanager.screens.parts.Theme
import com.moneymanager.screens.parts.Words

/** From this width on, the rows, the rules and the record are side by side. */
internal val THREE_COLUMNS = 720.dp

@Composable
internal fun PaneScope.EditorPane(
    session: EditorSession,
    ref: StrategyRef,
    /** Told the name under which a proposed strategy was saved. */
    made: PaneScope.(String) -> Unit,
    onDone: () -> Unit,
) {
    val state by session.state.collectAsState()
    if (!state.loaded) {
        PageColumn { Loading() }
        return
    }
    if (state.draft == null && state.text == null) {
        PageColumn {
            PageHeading(ref.name, back = back)
            Empty("There is no strategy of this name.")
        }
        return
    }
    var section by rememberSaveable(ref.name) { mutableStateOf<EditorSection?>(null) }
    var copying by rememberSaveable(ref.name) { mutableStateOf(false) }
    if (copying) {
        NameDialog(
            "Save as a copy",
            suffix = "",
            create = "${ref.name} copy",
            onResult = { name ->
                copying = false
                if (name != null) session.saveCopy(name) { open(StrategyRef(it, ref.source)) }
            },
        )
    }
    val sections = state.sections()
    val shown =
        section?.takeIf { it in sections }
            ?: if (state.draft?.api != null) EditorSection.REQUESTS else EditorSection.RULES
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = if (Theme.smallScreen) 20.dp else 36.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
            Heading(state, session, onCopy = { copying = true }) {
                session.discard()
                onDone()
                close()
            }
            TopLine(state, session, returnsToFile = ref.allowColumns) { name -> made(name) }
            if (state.notes.isNotEmpty()) MadeNotes(state.notes, session::dismissNotes)
            if (state.text == null) Choices(sections, shown, { section = it }, { it.title })
        }
        Rule()
        when {
            state.text != null -> {
                TextEditor(state, session)
            }

            state.trying != null -> {
                TryPane(state, checkNotNull(state.trying), session)
            }

            shown == EditorSection.REQUESTS -> {
                BoxWithConstraints(Modifier.fillMaxSize()) { RequestsPane(state, session, wide = maxWidth >= THREE_COLUMNS) }
            }

            shown == EditorSection.SERVER -> {
                PageColumn(Modifier.fillMaxSize()) { ServerSettings(state, session) { open(ConnectionRef(it)) } }
            }

            shown == EditorSection.RULES || shown == EditorSection.TEXT -> {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    Workbench(state, session, textRules = shown == EditorSection.TEXT, wide = maxWidth >= THREE_COLUMNS)
                }
            }

            else -> {
                PageColumn(Modifier.fillMaxSize()) { Settings(shown, state, session) }
            }
        }
    }
}

@Composable
private fun PaneScope.Heading(
    state: EditorState,
    session: EditorSession,
    onCopy: () -> Unit,
    onCancel: () -> Unit,
) {
    val draft = state.draft
    PageHeading(
        state.name,
        facts = listOfNotNull("Came with the app".takeIf { state.builtIn }),
        back = back,
        actions =
            listOf(
                PageAction(if (state.text == null) "As text" else "As a form", enabled = draft != null) {
                    session.asText(state.text == null)
                },
                PageAction("Undo", enabled = state.canUndo, run = session::undo),
                PageAction("Redo", enabled = state.canRedo, run = session::redo),
                PageAction("Save as a copy", enabled = draft != null && state.toFix == 0, run = onCopy, writes = true),
                PageAction("Cancel", run = onCancel),
            ),
    )
}

/** The verdict, always over the whole sample, the file it is tried on, and Save. */
@Composable
private fun TopLine(
    state: EditorState,
    session: EditorSession,
    returnsToFile: Boolean,
    made: (String) -> Unit,
) {
    val api = state.draft?.api != null
    val picker =
        rememberMultipleBinaryFilePicker(listOf("*/*")) { picked ->
            picked.firstOrNull()?.let { session.chooseFile(it.fileName, it.bytes) }
        }
    var showing by rememberSaveable(state.name) { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            val verdict =
                state.reading?.verdict
                    ?: if (api) "Choose a download to try it on, or try the server." else "Choose a file to try it on."
            Words(verdict, style = Theme.type.name)
            if (state.stale) {
                Words(
                    "These are of the last version that could be tried.",
                    style = Theme.type.small,
                    color = Theme.colours.doubt,
                )
            }
            state.sampleProblem?.let { Words(it, style = Theme.type.small, color = Theme.colours.wrong) }
        }
        val save = {
            // A strategy that was made or widened for a file returns to it.
            val returns = state.new || returnsToFile
            val name = state.draft?.name.orEmpty()
            session.save { if (returns) made(name) }
        }
        PrimaryButton(PageAction(state.saveLabel, enabled = state.canSave, run = save, writes = true))
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        if (state.draft != null) {
            PickerButton(
                "Tried on: ${state.sample ?: if (api) "no download" else "no file"}",
                rows = { query ->
                    PickerRows(
                        state.samples
                            .filter { it.name.contains(query, ignoreCase = true) }
                            .map { sample -> PickerRow(sample.name, marked = sample.name == state.sample) { session.choose(sample) } },
                        pinned =
                            listOf(
                                PickerRow(if (api) "A download file from this computer…" else "A file from this computer…") {
                                    picker.launch()
                                },
                            ),
                    )
                },
            )
        }
        if (api && state.trying == null) TextAction(PageAction("Try the server", run = session.server::start))
        state.changes?.takeIf { it.differences.isNotEmpty() }?.let { changes ->
            TextAction(PageAction("${changes.summary}: ${if (showing) "hide" else "show"}") { showing = !showing })
        }
        state.readingRows?.let { Words("Reading… $it rows", style = Theme.type.small, color = Theme.colours.quiet) }
    }
    if (showing) state.changes?.takeIf { it.differences.isNotEmpty() }?.let { Changes(it, session) }
    state.notice?.let { Notice(it) }
}

/** What was guessed or copied to make a first draft, until it is put away. */
@Composable
private fun MadeNotes(
    notes: List<String>,
    onDismiss: () -> Unit,
) {
    Column {
        notes.forEach { Words(it, style = Theme.type.small, color = Theme.colours.quiet) }
        TextAction(PageAction("Put this away", run = onDismiss))
    }
}

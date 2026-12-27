package com.moneymanager.ui.screens.strategy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import com.moneymanager.database.Ledger
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.rules.FileKind
import com.moneymanager.presenter.core.StrategyRef
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.setup.ConnectionRef
import com.moneymanager.presenter.strategy.EditorSession
import com.moneymanager.presenter.strategy.EditorState
import com.moneymanager.ui.components.AboveList
import com.moneymanager.ui.components.Choices
import com.moneymanager.ui.components.Empty
import com.moneymanager.ui.components.Loading
import com.moneymanager.ui.components.NameDialog
import com.moneymanager.ui.components.Notice
import com.moneymanager.ui.components.PageColumn
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.PickerButton
import com.moneymanager.ui.components.PickerRow
import com.moneymanager.ui.components.PickerRows
import com.moneymanager.ui.components.PrimaryButton
import com.moneymanager.ui.components.Rule
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.TextInput
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.foundation.PaneScope

/** From this width on, the rows, the rules and the record are side by side. */
internal val THREE_COLUMNS = 720.dp

/** Under this height the editor scrolls as a whole. */
private val SHORT_WINDOW = 560.dp

@Composable
internal fun PaneScope.EditorPane(
    session: EditorSession,
    ref: StrategyRef,
    /** Told the name under which a proposed strategy was saved. */
    made: PaneScope.(String) -> Unit,
    /** Reads the files that the saved strategy read, and shows what would differ. */
    readAgain: PaneScope.(Set<SourceKey>) -> Unit,
    ledger: Ledger,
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
    var renaming by rememberSaveable(ref.name) { mutableStateOf(false) }
    var leaving by rememberSaveable(ref.name) { mutableStateOf(false) }
    // A strategy that was made or widened for a file returns to it.
    val returns = state.new || ref.allowColumns
    val saved = { if (returns) made(state.draft?.name.orEmpty()) }
    if (renaming) {
        NameDialog(
            "Rename",
            suffix = "",
            create = ref.name,
            field = "Its new name",
            make = "Rename",
            onResult = { name ->
                renaming = false
                if (name != null) {
                    session.rename(name) {
                        onDone()
                        replace(StrategyRef(it, ref.source))
                    }
                }
            },
        )
    }
    if (leaving) {
        LeavingDialog(
            canSave = state.canSave,
            onSave = {
                leaving = false
                session.save {
                    saved()
                    if (!returns) close()
                }
            },
            onKeep = {
                leaving = false
                back?.run?.invoke()
            },
            onThrowAway = {
                leaving = false
                session.discard()
                onDone()
                close()
            },
            onStay = { leaving = false },
        )
    }
    state.elsewhere?.let { elsewhere ->
        ElsewhereDialog(
            elsewhere,
            onKeepMine = { session.save(overwrite = true) { saved() } },
            onTakeTheirs = session::takeTheirs,
            onCopy = {
                session.notElsewhere()
                copying = true
            },
            onDismiss = session::notElsewhere,
        )
    }
    val sections = state.sections()
    val shown =
        section?.takeIf { it in sections }
            ?: if (state.draft?.api != null) EditorSection.REQUESTS else EditorSection.RULES
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // In a short window, such as a phone held sideways, the heading would leave the rows no room: it scrolls away.
        val short = maxHeight < SHORT_WINDOW
        val body = if (short) Modifier.height(maxHeight) else Modifier
        Column(if (short) Modifier.verticalScroll(rememberScrollState()) else Modifier.fillMaxSize()) {
            val padding = Modifier.padding(horizontal = if (Theme.smallScreen) 20.dp else 36.dp, vertical = 8.dp)
            val above: @Composable ColumnScope.() -> Unit = {
                Heading(
                    state,
                    session,
                    back = back?.let { PageAction(it.label) { if (state.changed && !state.new) leaving = true else it.run() } },
                    onCopy = { copying = true },
                    onRename = { renaming = true },
                ) {
                    session.discard()
                    onDone()
                    close()
                }
                TopLine(state, session) { saved() }
                Kept(state, session) { session.readAgain { readAgain(it) } }
                if (state.notes.isNotEmpty()) MadeNotes(state.notes, session::dismissNotes)
                if (state.text == null) Choices(sections, shown, { section = it }, { section -> section.titleIn(state) })
            }
            // Where the whole editor scrolls, what is above needs no scrolling of its own.
            if (short) Column(padding, Arrangement.spacedBy(8.dp), content = above) else AboveList(padding, above)
            Rule()
            val report = state.wouldAdd
            Box(if (short) body else Modifier.weight(1f)) {
                when {
                    report != null -> {
                        PageColumn(Modifier.fillMaxSize()) { WouldAdd(report, ledger, session.checking::closeReport) }
                    }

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
    }
}

@Composable
private fun Heading(
    state: EditorState,
    session: EditorSession,
    back: PageAction?,
    onCopy: () -> Unit,
    onRename: () -> Unit,
    onCancel: () -> Unit,
) {
    val draft = state.draft
    val tried = draft != null && state.toFix == 0
    val added = session.added.takeIf { state.addable }
    PageHeading(
        state.name,
        facts = listOfNotNull("Came with the app".takeIf { state.builtIn }),
        back = back,
        actions =
            listOfNotNull(
                PageAction(if (state.text == null) "As text" else "As a form", enabled = draft != null) {
                    session.asText(state.text == null)
                },
                PageAction("Undo", enabled = state.canUndo, run = session::undo),
                PageAction("Redo", enabled = state.canRedo, run = session::redo),
                PageAction("Check all its files", enabled = tried && state.saved != null, run = session.checking::checkAll),
                PageAction("See what it would add", enabled = tried && added != null) { added?.let(session.checking::wouldAdd) },
                PageAction("Save as a copy", enabled = tried, run = onCopy, writes = true),
                PageAction("Rename", enabled = !state.changed, run = onRename, writes = true).takeIf { state.ownCopy },
                PageAction("Back to the built-in one", run = session::backToBuiltIn, writes = true).takeIf { state.changedBuiltIn },
                PageAction("Cancel", run = onCancel),
            ),
    )
}

/** The verdict, always over the whole sample, the file it is tried on, and Save. */
@Composable
private fun TopLine(
    state: EditorState,
    session: EditorSession,
    onSaved: () -> Unit,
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
                    ?: when {
                        // A file is chosen: what is wrong with it is said below.
                        state.sampleProblem != null -> "It couldn't be tried."

                        state.readingRows != null -> "Reading it."

                        api -> "Choose a download to try it on, or try the server."

                        else -> "Choose a file to try it on."
                    }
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
        val save = { session.save { onSaved() } }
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
        if (state.asksAccount) {
            TextInput(
                state.account,
                session::tryAccount,
                "Try it as the account",
                Modifier.width(260.dp),
                placeholder = "The chosen account",
            )
        }
        state.changes?.takeIf { it.differences.isNotEmpty() }?.let { changes ->
            TextAction(PageAction("${changes.summary}: ${if (showing) "hide" else "show"}") { showing = !showing })
        }
        state.readingSays?.let {
            Words(it, style = Theme.type.small, color = Theme.colours.quiet)
            TextAction(PageAction("Stop", run = session::stopReading))
        }
    }
    if (showing) state.changes?.takeIf { it.differences.isNotEmpty() }?.let { Changes(it, session) }
    state.notice?.let { Notice(it) }
}

private fun EditorSection.titleIn(state: EditorState): String =
    if (this == EditorSection.TEXT && state.draft?.recognise?.kind != FileKind.PDF) "Lines above the heading" else title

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

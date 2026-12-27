package com.moneymanager.ui.screens.strategy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.unit.dp
import com.moneymanager.database.Ledger
import com.moneymanager.importengineapi.ImportReport
import com.moneymanager.presenter.imports.ReportKind
import com.moneymanager.presenter.imports.ReportView
import com.moneymanager.presenter.imports.reportContext
import com.moneymanager.presenter.imports.reportView
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.strategy.AllFilesView
import com.moneymanager.presenter.strategy.EditorSession
import com.moneymanager.presenter.strategy.EditorState
import com.moneymanager.presenter.strategy.Elsewhere
import com.moneymanager.ui.components.AppDialog
import com.moneymanager.ui.components.Loading
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.screens.importdirectory.ReportContent

/** How many of the files that differ are named. */
private const val LISTED_FILES = 20

/** A draft that wasn't saved, what was saved over it, and what a save left to do. */
@Composable
internal fun Kept(
    state: EditorState,
    session: EditorSession,
    onReadAgain: () -> Unit,
) {
    if (state.kept != null) {
        Column {
            Words("A draft of this wasn't saved.", style = Theme.type.small, color = Theme.colours.doubt)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                TextAction(PageAction("Use it", run = session::useKept))
                TextAction(PageAction("Throw it away", run = session::throwAwayKept))
            }
        }
    }
    if (state.readAgain.isNotEmpty()) {
        val count = state.readAgain.size
        val read = if (count == 1) "1 file was" else "$count files were"
        TextAction(PageAction("$read read with this. See what would differ", run = onReadAgain))
    }
    state.allFiles?.let { AllFiles(it, session) }
    if (state.workingOut) Words("Working out what it would add…", style = Theme.type.small, color = Theme.colours.quiet)
}

@Composable
private fun AllFiles(
    all: AllFilesView,
    session: EditorSession,
) {
    Column {
        Words(all.summary, style = Theme.type.name)
        all.files.filter { it.differs }.take(LISTED_FILES).forEach { file ->
            Words("${file.name}: ${file.says}", style = Theme.type.small)
        }
        TextAction(PageAction("Put this away", run = session.checking::closeAll))
    }
}

/** Asked before the editor is left with a draft that isn't saved. */
@Composable
internal fun LeavingDialog(
    canSave: Boolean,
    onSave: () -> Unit,
    onKeep: () -> Unit,
    onThrowAway: () -> Unit,
    onStay: () -> Unit,
) {
    AppDialog(
        "This isn't saved",
        onDismiss = onStay,
        buttons = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                TextAction(PageAction("Stay", run = onStay))
                TextAction(PageAction("Throw it away", run = onThrowAway))
                TextAction(PageAction("Keep the draft", run = onKeep))
                TextAction(PageAction("Save it", enabled = canSave, run = onSave, writes = true))
            }
        },
    ) {
        Words("The draft can be saved, kept on this device for later, or thrown away.")
    }
}

/** Someone else saved the strategy while it was edited. */
@Composable
internal fun ElsewhereDialog(
    elsewhere: Elsewhere,
    onKeepMine: () -> Unit,
    onTakeTheirs: () -> Unit,
    onCopy: () -> Unit,
    onDismiss: () -> Unit,
) {
    AppDialog(
        "It was changed since you opened it",
        onDismiss = onDismiss,
        buttons = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                TextAction(PageAction("Keep mine", run = onKeepMine, writes = true))
                TextAction(PageAction("Take theirs", run = onTakeTheirs))
                TextAction(PageAction("Save as a copy", run = onCopy, writes = true))
            }
        },
    ) {
        Words("The two differ in: ${elsewhere.differences.joinToString()}")
    }
}

/** What adding the sample as the draft reads it would do, which can only be put away. */
@Composable
internal fun PaneScope.WouldAdd(
    report: ImportReport,
    ledger: Ledger,
    onDone: () -> Unit,
) {
    val view by produceState<ReportView?>(null, report) {
        value =
            reportView(
                ReportKind.ADDING,
                report,
                saved = false,
                context = reportContext(ledger.database),
                dismiss = PageAction("Not now", run = onDone),
            )
    }
    view?.let { ReportContent(it, closes = false, backs = false) } ?: Loading()
}

package com.moneymanager.ui.screens.importdirectory

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.TransactionRef
import com.moneymanager.presenter.imports.MERGE_LABEL
import com.moneymanager.presenter.imports.ReportRow
import com.moneymanager.presenter.imports.ReportSection
import com.moneymanager.presenter.imports.ReportView
import com.moneymanager.presenter.imports.ReviewRef
import com.moneymanager.presenter.imports.RunState
import com.moneymanager.presenter.imports.Runs
import com.moneymanager.presenter.imports.SourceRef
import com.moneymanager.presenter.imports.SourceRowRef
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.Standing
import com.moneymanager.query.SourceSpot
import com.moneymanager.ui.components.CredentialsPrompt
import com.moneymanager.ui.components.Empty
import com.moneymanager.ui.components.Folded
import com.moneymanager.ui.components.LinkRow
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.PageColumn
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.PickerButton
import com.moneymanager.ui.components.PickerRow
import com.moneymanager.ui.components.PickerRows
import com.moneymanager.ui.components.PrimaryButton
import com.moneymanager.ui.components.Rule
import com.moneymanager.ui.components.Section
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.Verdict
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.components.WorkingOut
import com.moneymanager.ui.foundation.PaneScope

/** A folded part of a report shows no more than this: the source and the account show the rest. */
private const val MOST_ROWS = 100

@Composable
internal fun PaneScope.ReportPage(
    runs: Runs,
    vault: CredentialVault,
    review: ReviewRef? = null,
) {
    val entry =
        if (review == null) {
            null
        } else {
            runs.reviews.entries
                .collectAsState()
                .value[review]
        }
    val state = if (review == null) runs.state.collectAsState().value else entry?.state ?: RunState.Idle
    CredentialsPrompt(vault)
    PageColumn {
        when (val run = state) {
            RunState.Idle -> {
                PageHeading("What this will do", back = back)
                Empty(if (review == null) "Nothing is being added" else "This review is no longer waiting")
            }

            is RunState.Working -> {
                PageHeading("What this will do", back = back)
                val detail = run.detail.takeUnless { it.isEmpty() || it == run.what }
                WorkingOut(
                    what = listOfNotNull(run.what, detail).joinToString(": "),
                    done = run.done,
                    stop = run.stop,
                )
            }

            is RunState.Message -> {
                PageHeading(entry?.title ?: "Sources", back = back)
                Verdict(if (run.failed) Standing.DIFFERS else Standing.AGREES, run.says)
                if (review != null) {
                    if (run.failed) entry?.retry?.let { TextAction(it) }
                    TextAction(
                        PageAction("Discard") {
                            runs.reviews.discard(review)
                            close()
                        },
                    )
                }
            }

            is RunState.Shown -> {
                ReportContent(run.view)
            }
        }
    }
}

@Composable
fun PaneScope.ReportContent(
    view: ReportView,
    /** Whether dismissing the report also leaves the page that shows it. */
    closes: Boolean = true,
    /** Whether its heading leads back, which it doesn't where another page's heading does. */
    backs: Boolean = true,
) {
    ReportDetails(view, back.takeIf { backs }, ::open, (::close).takeIf { closes })
}

@Composable
fun ReportDetails(
    view: ReportView,
    back: PageAction? = null,
    open: ((PageRef) -> Unit)? = null,
    close: (() -> Unit)? = null,
    showDismiss: Boolean = true,
) {
    PageHeading(view.title, facts = listOf(view.subtitle).filter { it.isNotEmpty() }, back = back)
    Verdict(if (view.needs) Standing.DIFFERS else Standing.AGREES, view.verdict)
    // Above the report, which can be far longer than the screen: nothing is saved until it is confirmed.
    view.confirm?.let { Words("The changes waiting here aren't saved until you choose ${it.label}.", Modifier.padding(vertical = 4.dp)) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        view.confirm?.let { PrimaryButton(it) }
        view.undo?.let { TextAction(it) }
        if (showDismiss) {
            val dismiss = view.dismiss
            TextAction(
                PageAction(dismiss.label) {
                    dismiss.run()
                    close?.invoke()
                },
            )
        }
    }
    for (question in view.questions) {
        Section(question.title) {
            Words(question.about, Modifier.padding(vertical = 4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                question.answers.forEach { TextAction(it) }
            }
            question.source?.let { source ->
                if (open != null) LinkRow("Its page", { open(SourceRef(source)) })
            }
        }
    }
    if (view.balances.isNotEmpty()) {
        Section("Balances after this") {
            for (line in view.balances) {
                ListRow(
                    line.account,
                    about = line.says,
                    standing = Standing.DIFFERS.takeIf { line.differs },
                    amounts = listOf(line.amount),
                )
                Rule()
            }
        }
    }
    view.sections.filter { it.standsOut }.forEach { part ->
        Section(part.title) { Rows(part, open) }
    }
    view.sections.filterNot { it.standsOut }.forEach { part ->
        var expanded by rememberSaveable(part.key) { mutableStateOf(false) }
        Folded(part.title, expanded, { expanded = it }, named = true) { Column { Rows(part, open) } }
    }
}

@Composable
private fun Rows(
    part: ReportSection,
    open: ((PageRef) -> Unit)?,
) {
    part.rows.take(MOST_ROWS).forEach { row ->
        ListRow(
            row.text,
            about = listOf(row.date, row.about).filter { it.isNotEmpty() }.joinToString(" · "),
            amounts = row.amounts,
            note = row.note,
            onClick = open?.let { leadsTo(row, it) },
        )
        if (row.actions.isNotEmpty() || row.choices.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.actions.forEach { TextAction(it) }
                if (row.choices.isNotEmpty()) ChoiceList(row.choices)
            }
        }
        Rule()
    }
    if (part.rows.size > MOST_ROWS) Words("and ${part.rows.size - MOST_ROWS} more")
}

private fun leadsTo(
    row: ReportRow,
    open: (PageRef) -> Unit,
): (() -> Unit)? {
    val source = row.source?.let { source -> row.at?.let { SourceRowRef(source, SourceSpot.Row(it)) } ?: SourceRef(source) }
    val ref = row.transaction?.let { TransactionRef(it) } ?: source ?: return null
    return { open(ref) }
}

/** One's own accounts, in a list that is searched. */
@Composable
private fun ChoiceList(choices: List<PageAction>) {
    PickerButton(
        MERGE_LABEL,
        { query ->
            PickerRows(
                choices
                    .filter { it.label.contains(query.trim(), ignoreCase = true) }
                    .map { choice -> PickerRow(choice.label) { choice.run() } },
            )
        },
        writes = true,
    )
}

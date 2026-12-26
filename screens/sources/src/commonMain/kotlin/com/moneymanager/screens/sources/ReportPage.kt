package com.moneymanager.screens.sources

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
import com.moneymanager.core.queries.SourceSpot
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.pages.frame.TransactionRef
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.parts.Standing
import com.moneymanager.pages.sources.MERGE_LABEL
import com.moneymanager.pages.sources.ReportRow
import com.moneymanager.pages.sources.ReportSection
import com.moneymanager.pages.sources.ReportView
import com.moneymanager.pages.sources.RunState
import com.moneymanager.pages.sources.Runs
import com.moneymanager.pages.sources.SourceRef
import com.moneymanager.pages.sources.SourceRowRef
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.parts.CredentialsPrompt
import com.moneymanager.screens.parts.Empty
import com.moneymanager.screens.parts.Folded
import com.moneymanager.screens.parts.LinkRow
import com.moneymanager.screens.parts.ListRow
import com.moneymanager.screens.parts.PageColumn
import com.moneymanager.screens.parts.PageHeading
import com.moneymanager.screens.parts.PickerButton
import com.moneymanager.screens.parts.PickerRow
import com.moneymanager.screens.parts.PickerRows
import com.moneymanager.screens.parts.PrimaryButton
import com.moneymanager.screens.parts.Rule
import com.moneymanager.screens.parts.Section
import com.moneymanager.screens.parts.TextAction
import com.moneymanager.screens.parts.Verdict
import com.moneymanager.screens.parts.Words
import com.moneymanager.screens.parts.WorkingOut

/** A folded part of a report shows no more than this: the source and the account show the rest. */
private const val MOST_ROWS = 100

@Composable
internal fun PaneScope.ReportPage(
    runs: Runs,
    vault: CredentialVault,
) {
    val state by runs.state.collectAsState()
    CredentialsPrompt(vault)
    PageColumn {
        when (val run = state) {
            RunState.Idle -> {
                PageHeading("What this will do", back = back)
                Empty("Nothing is being added")
            }

            is RunState.Working -> {
                PageHeading("What this will do", back = back)
                WorkingOut(what = run.what, stop = run.stop)
            }

            is RunState.Message -> {
                PageHeading("Sources", back = back)
                Verdict(if (run.failed) Standing.DIFFERS else Standing.AGREES, run.says)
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
    PageHeading(view.title, facts = listOf(view.subtitle).filter { it.isNotEmpty() }, back = back.takeIf { backs })
    Verdict(if (view.needs) Standing.DIFFERS else Standing.AGREES, view.verdict)
    for (question in view.questions) {
        Section(question.title) {
            Words(question.about, Modifier.padding(vertical = 4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                question.answers.forEach { TextAction(it) }
            }
            question.source?.let { source -> LinkRow("Its page", { open(SourceRef(source)) }) }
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
        Section(part.title) { Rows(part) }
    }
    view.sections.filterNot { it.standsOut }.forEach { part ->
        var open by rememberSaveable(part.key) { mutableStateOf(false) }
        Folded(part.title, open, { open = it }, named = true) { Column { Rows(part) } }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        view.confirm?.let { PrimaryButton(it) }
        view.undo?.let { TextAction(it) }
        val dismiss = view.dismiss
        TextAction(
            PageAction(dismiss.label) {
                dismiss.run()
                if (closes) close()
            },
        )
    }
}

@Composable
private fun PaneScope.Rows(part: ReportSection) {
    part.rows.take(MOST_ROWS).forEach { row ->
        ListRow(
            row.text,
            about = listOf(row.date, row.about).filter { it.isNotEmpty() }.joinToString(" · "),
            amounts = row.amounts,
            note = row.note,
            onClick = leadsTo(row),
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

private fun PaneScope.leadsTo(row: ReportRow): (() -> Unit)? {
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

package com.moneymanager.ui.screens.todo

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.imports.ReportRef
import com.moneymanager.presenter.imports.RunState
import com.moneymanager.presenter.imports.Runs
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.todo.QuestionPageRef
import com.moneymanager.presenter.todo.ToDoLine
import com.moneymanager.presenter.todo.ToDoPages
import com.moneymanager.presenter.todo.ToDoPart
import com.moneymanager.presenter.todo.ToDoSaves
import com.moneymanager.ui.components.AskDialog
import com.moneymanager.ui.components.Empty
import com.moneymanager.ui.components.Folded
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.Notice
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.Section
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent

/** How many more lines of a part are shown each time. */
private const val MORE = 50

/** Every question in its parts, or with [account] those about one account. */
@Composable
internal fun PaneScope.ToDoListPane(
    pages: ToDoPages,
    saves: ToDoSaves,
    account: Long?,
    runs: Runs? = null,
) {
    var more by remember { mutableStateOf(emptyMap<ToDoPart, Int>()) }
    val result by readCached("todo.list", pages, people, account, more) { pages.list(people, account, more) }
    val state by saves.queue.state.collectAsState()
    val report = (runs?.state?.collectAsState()?.value as? RunState.Shown)?.view?.takeIf { it.confirm != null }
    val reviews =
        runs
            ?.reviews
            ?.entries
            ?.collectAsState()
            ?.value
            .orEmpty()
            .filterValues { !it.applied }
    SaveAsking(saves)
    var putOffOpen by rememberSaveable { mutableStateOf(false) }
    ReadContent(result) { list ->
        LazyColumn(Modifier.padding(horizontal = if (Theme.smallScreen) 20.dp else 24.dp)) {
            item("heading") {
                val title = if (account == null) "To do" else "Questions about this account"
                val waiting = list.number + reviews.size + if (report == null) 0 else 1
                val facts = if (waiting > 0) listOf("$waiting waiting") else emptyList()
                PageHeading(title, facts = facts, back = back)
            }
            item("saves") { Saving(saves) { open(it) } }
            if (report != null) {
                item("report") {
                    ListRow(report.title, about = report.subtitle, chosen = chosen == ReportRef, onClick = { open(ReportRef) })
                }
            }
            for ([ref, entry] in reviews) {
                item(ref.toString()) {
                    val shown = entry.state as? RunState.Shown
                    val label = shown?.view?.title ?: entry.title
                    val about =
                        when (val review = entry.state) {
                            is RunState.Working -> review.what
                            is RunState.Message -> review.says
                            else -> shown?.view?.subtitle.orEmpty()
                        }
                    ListRow(label, about = about, chosen = chosen == ref, onClick = { open(ref) })
                }
            }
            if (list.isEmpty && report == null && reviews.isEmpty()) item("nothing") { Empty("Everything has been understood") }
            for (group in list.groups) {
                item("part ${group.part}") { Section(group.part.title, Modifier.padding(top = 14.dp), "${group.total}") {} }
                // What is being saved is answered, as far as the person is concerned.
                val waiting = group.lines.filter { it.ref.question !in state.saving }
                items(waiting.size, { waiting[it].ref.toString() }) { Line(waiting[it]) }
                if (group.total > group.lines.size) {
                    item("more ${group.part}") {
                        TextAction(
                            PageAction("Show more of ${group.total - group.lines.size}") {
                                more = more + (group.part to (more[group.part] ?: 0) + MORE)
                            },
                        )
                    }
                }
            }
            if (list.putOff.isNotEmpty()) {
                item("put off") {
                    Folded("Put off", putOffOpen, { putOffOpen = it }, Modifier.padding(top = 14.dp), "${list.putOff.size}") {
                        list.putOff.forEach { Line(it) }
                    }
                }
            }
            if (list.others > 0) {
                item("others") {
                    val words = if (list.others == 1) "1 more is" else "${list.others} more are"
                    Words("$words about other people's accounts", style = Theme.type.small, color = Theme.colours.quiet)
                }
            }
        }
    }
}

/** What is being saved, what couldn't be, and the undo of the last. */
@Composable
private fun Saving(
    saves: ToDoSaves,
    open: (QuestionPageRef) -> Unit,
) {
    val state by saves.queue.state.collectAsState()
    Column(Modifier.padding(top = 8.dp)) {
        if (state.saving.isNotEmpty()) Words("Saving", style = Theme.type.small, color = Theme.colours.quiet)
        for ([question, reason] in state.refused) {
            Notice(
                "Couldn't save an answer: $reason",
                action =
                    PageAction("Open it") {
                        saves.queue.reopened(question)
                        open(QuestionPageRef(question))
                    },
            )
        }
        if (state.saved?.undo != null) Notice("Saved", action = PageAction("Undo", writes = true) { saves.queue.undo() })
    }
}

/** An answer that changes more than the question showed is agreed to before it is saved. */
@Composable
internal fun SaveAsking(saves: ToDoSaves) {
    val state by saves.queue.state.collectAsState()
    val asking = state.asking ?: return
    AskDialog(
        "Save this answer",
        asking.preview,
        PageAction("Save", writes = true) { saves.queue.answer(true) },
        PageAction("Don't save") { saves.queue.answer(false) },
    )
}

@Composable
private fun PaneScope.Line(line: ToDoLine) {
    ListRow(line.title, about = line.about, chosen = chosen == line.ref, onClick = { open(line.ref) })
}

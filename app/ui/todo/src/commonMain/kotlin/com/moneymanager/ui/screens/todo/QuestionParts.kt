package com.moneymanager.ui.screens.todo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.imports.ReportRef
import com.moneymanager.presenter.imports.Runs
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.dateText
import com.moneymanager.presenter.todo.Answer
import com.moneymanager.presenter.todo.FileChoice
import com.moneymanager.presenter.todo.PairLine
import com.moneymanager.presenter.todo.Pick
import com.moneymanager.presenter.todo.PutOff
import com.moneymanager.presenter.todo.QuestionPage
import com.moneymanager.presenter.todo.ToDoPages
import com.moneymanager.ui.components.DateInput
import com.moneymanager.ui.components.Picker
import com.moneymanager.ui.components.PickerRow
import com.moneymanager.ui.components.PickerRows
import com.moneymanager.ui.components.PrimaryButton
import com.moneymanager.ui.components.Remark
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.TickBox
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.foundation.PaneScope
import kotlinx.coroutines.launch

/** How many pairs are shown at first, and how many more each time. */
private const val PAIRS = 50

/** A tick for each pair, which are all taken as one payment unless it is taken off. */
@Composable
internal fun Pairs(
    pages: ToDoPages,
    page: QuestionPage,
    pairs: List<PairLine>,
    save: (Answer) -> Unit,
) {
    var off by remember(page.ref) { mutableStateOf(emptySet<List<Long>>()) }
    var shown by remember(page.ref) { mutableStateOf(PAIRS) }
    Column(Modifier.padding(top = 14.dp), Arrangement.spacedBy(2.dp)) {
        for (pair in pairs.take(shown)) {
            TickBox(
                "${pair.date}  ·  ${pair.amount.number} ${pair.amount.asset}  ·  ${pair.words}",
                pair.records !in off,
                { ticked -> off = if (ticked) off - setOf(pair.records) else off + setOf(pair.records) },
                writes = true,
            )
        }
        if (pairs.size > shown) TextAction(PageAction("Show more of ${pairs.size - shown}") { shown += PAIRS })
        val ticked = pairs.indices.filterTo(mutableSetOf()) { pairs[it].records !in off }
        val yes = pages.pairsAnswer(pairs, ticked)
        Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(16.dp)) {
            PrimaryButton(PageAction(yes?.label ?: "Yes", yes != null, writes = true) { yes?.let(save) })
            TextAction(PageAction("No, none of them is", writes = true) { save(pages.noPairs(pairs)) })
        }
    }
}

/** Which account the files are for. Reading them shows what it would add, which a person then saves. */
@Composable
internal fun PaneScope.FilesChoice(
    runs: Runs,
    choice: FileChoice,
) {
    var account by remember(choice) { mutableStateOf<Pick?>(null) }
    Column(Modifier.padding(top = 14.dp), Arrangement.spacedBy(8.dp)) {
        Picker("It is for", account?.name.orEmpty(), { query ->
            PickerRows(
                choice.accounts.filter { it.name.contains(query, ignoreCase = true) }.map { pick ->
                    PickerRow(pick.name) { account = pick }
                },
            )
        })
        val folder = choice.folder

        fun read(directory: String?) {
            val chosen = account ?: return
            val source = choice.source
            if (source != null) {
                runs.readFileFor(source, chosen.name)
            } else if (folder != null) {
                runs.readFolderFor(folder, choice.files.toSet(), chosen.id to chosen.name, directory)
            }
            open(ReportRef)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            val these = if (choice.files.size == 1) "Read this file" else "Read these ${choice.files.size} files"
            PrimaryButton(PageAction(these, account != null, writes = true) { read(null) })
            if (folder != null) {
                val whole = if (choice.directory.isEmpty()) "the whole folder" else "all of ${choice.directory}"
                TextAction(PageAction("It is for $whole", account != null, writes = true) { read(choice.directory) })
            }
        }
    }
}

@Composable
internal fun PutOffPart(
    pages: ToDoPages,
    page: QuestionPage,
    done: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var busy by remember(page.ref) { mutableStateOf(false) }
    var dating by remember(page.ref) { mutableStateOf(false) }
    var date by remember(page.ref) { mutableStateOf("") }

    fun change(
        work: suspend () -> Unit,
        after: () -> Unit,
    ) {
        busy = true
        scope.launch {
            work()
            after()
            busy = false
        }
    }
    Column(Modifier.padding(top = 18.dp)) {
        val until = page.putOffUntil
        if (until != null) {
            Remark("Put off until ${dateText(until)}")
            TextAction(PageAction("Ask again now", !busy, writes = true) { change({ pages.askAgain(page.ref) }) {} })
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Words("Put off:")
                for (length in PutOff.entries) {
                    TextAction(PageAction(length.label, !busy, writes = true) { change({ pages.putOff(page.ref, length) }, done) })
                }
                TextAction(PageAction("Until a date", !busy, writes = true) { dating = !dating })
            }
            if (dating) {
                val day = pages.putOffDay(date)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    DateInput(date, { date = it }, pages.currentDay(), Modifier.weight(1f), "Until", pages.currentDay())
                    TextAction(
                        PageAction("Put off", !busy && day != null, writes = true) {
                            day?.let { change({ pages.putOffUntil(page.ref, it) }, done) }
                        },
                    )
                }
            }
        }
    }
}

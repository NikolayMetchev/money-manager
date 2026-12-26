package com.moneymanager.screens.todo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.pages.frame.NotCountedRef
import com.moneymanager.pages.frame.TransactionRef
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.parts.dateText
import com.moneymanager.pages.todo.PutOff
import com.moneymanager.pages.todo.QuestionPage
import com.moneymanager.pages.todo.QuestionPageRef
import com.moneymanager.pages.todo.ToDoPages
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.frame.ReadContent
import com.moneymanager.screens.parts.Asking
import com.moneymanager.screens.parts.Choices
import com.moneymanager.screens.parts.DetailPage
import com.moneymanager.screens.parts.ListRow
import com.moneymanager.screens.parts.PrimaryButton
import com.moneymanager.screens.parts.Remark
import com.moneymanager.screens.parts.Section
import com.moneymanager.screens.parts.TextAction
import com.moneymanager.screens.parts.TextInput
import com.moneymanager.screens.parts.Words
import com.moneymanager.screens.parts.rememberAsking
import kotlinx.coroutines.launch

/** With more answers than this there is a box to find one in. */
private const val FIND_FROM = 8

/** The most answers that are shown at once. */
private const val MOST_ANSWERS = 8

/** The page of an event that isn't counted: the question about it, where it is answered. */
@Composable
internal fun PaneScope.NotCountedPane(
    pages: ToDoPages,
    ref: NotCountedRef,
) {
    val result by read(pages, ref) { pages.aboutEvent(ref.record) }
    // The question stays while its answer is being saved, after which the event is counted and no longer found.
    var found by remember(ref) { mutableStateOf<QuestionPageRef?>(null) }
    ReadContent(result) { question ->
        LaunchedEffect(question) { if (question != null) found = question }
        val shown = question ?: found
        if (shown == null) DetailPage("This is counted now", back = back) else QuestionPane(pages, shown)
    }
}

/** One question, with what each source says, its answers, and putting it off. */
@Composable
internal fun PaneScope.QuestionPane(
    pages: ToDoPages,
    ref: QuestionPageRef,
) {
    val result by read(pages, ref) { pages.question(ref.question) }
    val asking = rememberAsking(ref)
    ReadContent(result) { page ->
        if (page == null) {
            DetailPage("This has been answered", back = back)
        } else {
            Question(pages, page, asking)
        }
    }
}

@Composable
private fun PaneScope.Question(
    pages: ToDoPages,
    page: QuestionPage,
    asking: Asking,
) {
    val next = { page.next?.let { replace(it) } ?: close() }
    val gap = page.gap?.let { rememberGapEntry(it) }
    var chosen by rememberSaveable(page.ref.toString()) { mutableStateOf(-1) }
    var find by rememberSaveable(page.ref.toString()) { mutableStateOf("") }
    DetailPage(page.title, back = back) {
        if (page.intro.isNotEmpty()) item("intro") { Words(page.intro) }
        if (page.meanwhile.isNotEmpty()) item("meanwhile") { Remark(page.meanwhile, Modifier.padding(vertical = 6.dp)) }
        saidPart(this@Question, page)
        if (gap != null) {
            item("gap") { gap.Content(this@Question, pages, asking, next) }
        } else {
            item("answers") {
                Answers(page, chosen, { chosen = it }, find, { find = it })
            }
            item("save") {
                val answer = page.answers.getOrNull(chosen)
                PrimaryButton(
                    PageAction(if (answer?.showFirst == true) "Continue" else "Save", answer != null && !asking.busy) {
                        val picked = answer ?: return@PageAction
                        asking.ask(onSaved = next) { pages.answer(picked, page.said.map { it.transaction }) }
                    },
                    Modifier.padding(top = 10.dp),
                )
            }
        }
        item("put off") { PutOffPart(pages, page) { next() } }
    }
}

private fun LazyListScope.saidPart(
    scope: PaneScope,
    page: QuestionPage,
) {
    if (page.said.isEmpty()) return
    item("said title") { Section("What each source says", Modifier.padding(top = 8.dp)) {} }
    items(page.said.size) { index ->
        val said = page.said[index]
        val transaction = said.transaction
        ListRow(
            said.source,
            about = listOf(said.date, said.words).filter(String::isNotEmpty).joinToString(", "),
            amounts = said.amounts,
            onClick = transaction?.let { { scope.open(TransactionRef(it)) } },
        )
    }
    if (page.more > 0) item("said more") { Remark("${page.more} more") }
}

@Composable
private fun Answers(
    page: QuestionPage,
    chosen: Int,
    onChoose: (Int) -> Unit,
    find: String,
    onFind: (String) -> Unit,
) {
    Column(Modifier.padding(top = 14.dp), Arrangement.spacedBy(4.dp)) {
        if (page.answers.size > FIND_FROM) TextInput(find, onFind, "Find an answer")
        val found = page.answers.indices.filter { page.answers[it].label.contains(find.trim(), ignoreCase = true) }
        val shown = found.take(MOST_ANSWERS)
        Choices(
            shown,
            chosen.takeIf { it >= 0 },
            onChoose,
            { index -> page.answers[index].let { listOf(it.label, it.detail).filter(String::isNotEmpty).joinToString("  ·  ") } },
            upright = true,
        )
        if (found.size > shown.size) Remark("${found.size - shown.size} more: type to find one")
    }
}

@Composable
private fun PutOffPart(
    pages: ToDoPages,
    page: QuestionPage,
    done: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var busy by remember(page.ref) { mutableStateOf(false) }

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
            TextAction(PageAction("Ask again now", !busy) { change({ pages.askAgain(page.ref) }) {} })
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Words("Put off:")
                for (length in PutOff.entries) {
                    TextAction(PageAction(length.label, !busy) { change({ pages.putOff(page.ref, length) }, done) })
                }
            }
        }
    }
}

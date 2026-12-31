package com.moneymanager.ui.screens.todo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.core.NotCountedRef
import com.moneymanager.presenter.imports.ReportRef
import com.moneymanager.presenter.imports.RunState
import com.moneymanager.presenter.imports.Runs
import com.moneymanager.presenter.imports.TypeFolderPayRef
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.todo.Answer
import com.moneymanager.presenter.todo.PairLine
import com.moneymanager.presenter.todo.QuestionPage
import com.moneymanager.presenter.todo.QuestionPageRef
import com.moneymanager.presenter.todo.ToDoPages
import com.moneymanager.presenter.todo.ToDoSaves
import com.moneymanager.ui.components.Asking
import com.moneymanager.ui.components.Choices
import com.moneymanager.ui.components.DetailPage
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.Notice
import com.moneymanager.ui.components.PrimaryButton
import com.moneymanager.ui.components.Remark
import com.moneymanager.ui.components.Section
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.TextInput
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.components.rememberAsking
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent
import com.moneymanager.ui.screens.transactions.comparisonTable

/** How many payments of a question are shown at first, and how many more each time. */
private const val PAYMENTS = 3
private const val MORE = 50

/** With more answers than this there is a box to find one in. */
private const val FIND_FROM = 8

/** The most answers that are shown at once. */
private const val MOST_ANSWERS = 8

/** The page of an event that isn't counted: the question about it, where it is answered. */
@Composable
internal fun PaneScope.NotCountedPane(
    pages: ToDoPages,
    saves: ToDoSaves,
    ref: NotCountedRef,
    runs: Runs?,
) {
    val result by readCached("todo.aboutEvent", pages, ref) { pages.aboutEvent(ref.record) }
    // The question stays while its answer is being saved, after which the event is counted and no longer found.
    var found by remember(ref) { mutableStateOf<QuestionPageRef?>(null) }
    ReadContent(result) { question ->
        LaunchedEffect(question) { if (question != null) found = question }
        val shown = question ?: found
        if (shown == null) DetailPage("This is counted now", back = back) else QuestionPane(pages, saves, shown, runs)
    }
}

/** One question, with what each source says, its answers, and putting it off. */
@Composable
internal fun PaneScope.QuestionPane(
    pages: ToDoPages,
    saves: ToDoSaves,
    ref: QuestionPageRef,
    runs: Runs?,
) {
    var payments by rememberSaveable(ref.toString()) { mutableStateOf(PAYMENTS) }
    val saving by saves.queue.state.collectAsState()
    val skip = saving.saving.toSet()
    val result by readCached("todo.question", pages, ref, payments, skip) { pages.question(ref.question, payments, skip) }
    val asking = rememberAsking(ref)
    // What has been saved since the question was opened says what answered it, should it be gone.
    var since by remember(ref) { mutableStateOf<Long?>(null) }
    LaunchedEffect(ref) { since = pages.latestChange() }
    var following by remember(ref) { mutableStateOf<QuestionPageRef?>(null) }
    if (Theme.smallScreen) SaveAsking(saves)
    ReadContent(result) { page ->
        if (page == null) {
            Answered(pages, since, following)
        } else {
            LaunchedEffect(page.next) { following = page.next }
            Question(pages, saves, page, asking, runs) { payments += MORE }
        }
    }
}

@Composable
private fun PaneScope.Question(
    pages: ToDoPages,
    saves: ToDoSaves,
    page: QuestionPage,
    asking: Asking,
    runs: Runs?,
    morePayments: () -> Unit,
) {
    val next = { page.next?.let { replace(it) } ?: close() }
    val gap = page.gap?.let { rememberGapEntry(saves, page.ref, it) }
    val state by saves.queue.state.collectAsState()
    var everything by rememberSaveable(page.ref.toString()) { mutableStateOf(false) }
    var name by rememberSaveable(page.ref.toString()) { mutableStateOf("") }
    val small = Theme.smallScreen
    val shown = page.said.map { it.transaction }
    // What goes further than the page is worked out in the background, and saved from its report.
    val review = { answer: Answer, to: Runs ->
        val report = to.review("${page.title} ${answer.label}") { pages.review(answer) }
        open(report)
    }
    // What needs no preview is saved while the next question is already there.
    val save = { answer: Answer, transactions: List<Long?> ->
        if (answer.showFirst) {
            asking.ask(onSaved = next) { pages.answer(answer, transactions) }
        } else {
            saves.save(page.ref, answer, transactions)
            next()
        }
    }
    var chosen by rememberSaveable(page.ref.toString()) { mutableStateOf(-1) }
    var find by rememberSaveable(page.ref.toString()) { mutableStateOf("") }
    DetailPage(page.title, back = back) {
        state.refused[page.ref]?.let { reason ->
            item("refused") {
                Notice("Couldn't save: $reason", action = PageAction("Dismiss") { saves.queue.reopened(page.ref) })
            }
        }
        if (page.intro.isNotEmpty()) item("intro") { Words(page.intro) }
        if (page.meanwhile.isNotEmpty()) item("meanwhile") { Remark(page.meanwhile, Modifier.padding(vertical = 6.dp)) }
        page.comparison?.let { comparisonTable(it, small, everything) { everything = true } }
        saidPart(this@Question, page, morePayments)
        // What is given stays on the page, whose other payments are still asked about.
        page.split?.let { split ->
            item("split") {
                SplitPayments(pages, page, split, asking.busy) { answer, transactions ->
                    if (runs != null) review(answer, runs) else asking.ask(onSaved = {}) { pages.answer(answer, transactions) }
                }
            }
        }
        val ignore = page.answers.singleOrNull()?.takeIf { it.ignoreFile != null }
        if (runs != null && page.answers.any { it.ignoreFile?.drivePdf == true }) {
            for (answer in page.answers) {
                val file = answer.ignoreFile ?: continue
                item("waiting file ${file.folderId} ${file.fileKey}") {
                    Words("${file.folder}/${file.path}")
                    if (file.drivePdf) {
                        // Looking for new files takes the one run there is, unlike a review.
                        val run by runs.state.collectAsState()
                        TextAction(
                            PageAction("Try again", run !is RunState.Working, writes = true) {
                                runs.lookForNew(setOf(file.folderId), setOf(file.path))
                                open(ReportRef)
                            },
                        )
                        TextAction(
                            PageAction("Type it as a payslip or P60", writes = true) {
                                open(TypeFolderPayRef(file.folderId, file.fileKey))
                            },
                        )
                    }
                    TextAction(PageAction("Leave it out", !asking.busy, writes = true) { save(answer, shown) })
                }
            }
        } else if (ignore != null) {
            item("ignore") {
                PrimaryButton(PageAction(ignore.label, !asking.busy, writes = true) { save(ignore, shown) })
            }
        } else if (gap != null) {
            item("gap") { gap.Content(this@Question, pages, save) }
        } else if (page.answers.isNotEmpty()) {
            item("answers") {
                Answers(page, chosen, { chosen = it }, find, { find = it })
            }
            item("save") {
                val answer = page.answers.getOrNull(chosen)
                val needsReview = answer?.showFirst == true
                PrimaryButton(
                    PageAction(
                        if (needsReview) "Continue" else "Save",
                        answer != null && !asking.busy,
                        writes = true,
                    ) {
                        val picked = answer ?: return@PageAction
                        if (needsReview && runs != null) {
                            review(picked, runs)
                            return@PageAction
                        }
                        save(picked, shown)
                    },
                    Modifier.padding(top = 10.dp),
                )
            }
        }
        if (page.pairs.isNotEmpty()) item("pairs") { Pairs(pages, page, page.pairs) { save(it, page.pairs.map(PairLine::transaction)) } }
        val files = page.files
        if (files != null && runs != null) item("files") { this@Question.FilesChoice(runs, files) }
        page.retry?.let { strategy ->
            if (runs != null) {
                item("retry") {
                    PrimaryButton(
                        PageAction("Try again", writes = true) {
                            runs.download(strategies = setOf(strategy))
                            open(ReportRef)
                        },
                        Modifier.padding(top = 10.dp),
                    )
                }
            }
        }
        page.form?.let { form -> item("form") { TextAction(PageAction("Something else …", writes = true) { open(form) }) } }
        page.new?.let { new ->
            item("new") {
                Row(Modifier.padding(top = 14.dp), Arrangement.spacedBy(12.dp), Alignment.Bottom) {
                    TextInput(name, { name = it }, new.label, Modifier.weight(1f))
                    val made = pages.newAnswer(new, name)
                    TextAction(PageAction("Add it", made != null && !asking.busy, writes = true) { made?.let { save(it, shown) } })
                }
            }
        }
        for (lead in page.leads) {
            item("lead ${lead.label}") { TextAction(PageAction(lead.label) { goTo(lead.place) }) }
        }
        item("put off") { PutOffPart(pages, page) { next() } }
    }
}

private fun LazyListScope.saidPart(
    scope: PaneScope,
    page: QuestionPage,
    more: () -> Unit,
) {
    if (page.said.isEmpty()) return
    item("said title") { Section(page.saidTitle, Modifier.padding(top = 8.dp)) {} }
    items(page.said.size) { index ->
        val said = page.said[index]
        val opens = said.opens
        ListRow(
            said.source,
            about = said.words,
            date = said.date,
            amounts = said.amounts,
            onClick = opens?.let { { scope.open(it) } },
        )
    }
    if (page.more > 0) item("said more") { TextAction(PageAction("Show more of ${page.more}", run = more)) }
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
            writes = true,
        )
        if (found.size > shown.size) Remark("${found.size - shown.size} more: type to find one")
    }
}

/** The question is gone: what answered it is said, with the way on to the next one. */
@Composable
private fun PaneScope.Answered(
    pages: ToDoPages,
    since: Long?,
    following: QuestionPageRef?,
) {
    val result by readCached("todo.answeredBy", pages, since) { since?.let { pages.answeredBy(it) } }
    DetailPage("This has been answered", back = back) {
        item("by") { ReadContent(result) { by -> if (by != null) Words("By $by.") } }
        following?.let { next -> item("next") { TextAction(PageAction("Next question") { replace(next) }) } }
    }
}

package com.moneymanager.tui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.moneymanager.importengineapi.QuestionRef
import com.moneymanager.presenter.core.NotCountedRef
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.core.filteredPeople
import com.moneymanager.presenter.todo.Answer
import com.moneymanager.presenter.todo.FileChoice
import com.moneymanager.presenter.todo.GapForm
import com.moneymanager.presenter.todo.Pick
import com.moneymanager.presenter.todo.PutOff
import com.moneymanager.presenter.todo.QuestionPage
import com.moneymanager.presenter.todo.QuestionPageRef
import com.moneymanager.presenter.todo.SplitForm
import com.moneymanager.presenter.todo.ToDoList
import com.moneymanager.presenter.todo.ToDoPart
import com.moneymanager.presenter.todo.scope
import com.moneymanager.presenter.transactions.JoinSide

internal val TODO_KEYS = listOf(KeyBinding("Enter", "Open the question"), KeyBinding("p", "Filter by person"))

internal val QUESTION_KEYS = listOf(KeyBinding("Enter", "Choose an answer, or do what the line says"), KeyBinding("Esc", "Back"))

private const val MORE = 50
private const val PAYMENTS = 3
private const val PAYMENTS_MORE = 50
private const val SPLIT = 50

/** What was typed into one question, which stays while the person is elsewhere. */
internal class QuestionState {
    val cursor = Cursor()
    var payments by mutableStateOf(PAYMENTS)
    val typed = mutableStateMapOf<Long, String>()
    var account by mutableStateOf<Pick?>(null)
    var accountChosen = false
    var asset by mutableStateOf<Pick?>(null)
    var unticked by mutableStateOf(emptySet<List<Long>>())
    var files by mutableStateOf<Pick?>(null)
    var name by mutableStateOf("")
    var splitOpen by mutableStateOf<Boolean?>(null)
    var splitTicked by mutableStateOf(emptySet<Long>())
    var splitShown by mutableStateOf(SPLIT)
    var splitAccount by mutableStateOf<Pick?>(null)
    var splitName by mutableStateOf("")
}

internal class ToDoState {
    val cursor = Cursor()
    var more by mutableStateOf(emptyMap<ToDoPart, Int>())
    var putOffOpen by mutableStateOf(false)
    val questions = mutableMapOf<QuestionRef, QuestionState>()
}

@Composable
internal fun ToDoPlace(
    scope: PlaceScope,
    account: Long?,
) {
    val state = scope.session.toDoState
    val pages = scope.pages
    val width = scope.width
    val chosen = pages.chosenPeople
    val read =
        read(pages.ledger, chosen, account, state.more) {
            pages.toDo.list(filteredPeople(chosen, pages.people.people()), account, state.more)
        }
    val list: ToDoList? = read.value
    val lines =
        if (list == null) {
            waitingLines(read)
        } else {
            buildList {
                if (list.isEmpty) add(note("Everything has been understood"))
                for (group in list.groups) {
                    add(heading("${group.part.title} · ${group.total}"))
                    for (line in group.lines) {
                        add(Line(columns("  ${line.title}", line.about, width), key = line.ref, open = { scope.session.open(line.ref) }))
                    }
                    if (group.total > group.lines.size) {
                        add(
                            Line("  Show more of ${group.total - group.lines.size}", key = "more ${group.part}", open = {
                                state.more += (group.part to (state.more[group.part] ?: 0) + MORE)
                            }),
                        )
                    }
                }
                if (list.putOff.isNotEmpty()) {
                    add(
                        Line("${if (state.putOffOpen) "▾" else "▸"} Put off · ${list.putOff.size}", key = "put off", open = {
                            state.putOffOpen = !state.putOffOpen
                        }),
                    )
                    if (state.putOffOpen) {
                        list.putOff.forEach { line ->
                            add(
                                Line(
                                    columns("  ${line.title}", line.about, width),
                                    key = line.ref,
                                    open = { scope.session.open(line.ref) },
                                ),
                            )
                        }
                    }
                }
                if (list.others > 0) {
                    val words = if (list.others == 1) "1 more is" else "${list.others} more are"
                    add(note("$words about other people's accounts"))
                }
            }
        }
    val title = if (account == null) "To do" else "Questions about this account"
    val header =
        listOf(
            heading(
                columns(
                    title,
                    list
                        ?.number
                        ?.takeIf { it > 0 }
                        ?.let { "$it waiting" }
                        .orEmpty(),
                    width,
                ),
            ),
        )
    Page(header, lines, state.cursor, width, scope.height) { event ->
        if (event.key == "p") scope.pickPeople()
        event.key == "p"
    }
}

/** The page of an event that isn't counted: the question about it, where it is answered. */
@Composable
internal fun NotCountedPlace(
    scope: PlaceScope,
    ref: NotCountedRef,
) {
    val read = read(scope.pages.ledger, ref) { scope.pages.toDo.aboutEvent(ref.record) }
    val question = read.value
    if (question != null) {
        QuestionPlace(scope, question)
    } else {
        val lines = if (read.done) listOf(note("This is counted now")) else waitingLines(read)
        Page(listOf(heading("Not counted")), lines, scope.session.cursor(ref), scope.width, scope.height)
    }
}

@Composable
internal fun QuestionPlace(
    scope: PlaceScope,
    ref: QuestionPageRef,
) {
    val state =
        scope.session.toDoState.questions
            .getOrPut(ref.question) { QuestionState() }
    val pages = scope.pages
    val read = read(pages.ledger, ref, state.payments) { pages.toDo.question(ref.question, state.payments) }
    val page = read.value
    val width = scope.width
    val lines =
        if (page == null) {
            if (read.done && read.failure == null) listOf(note("This has been answered")) else waitingLines(read)
        } else {
            scope.questionLines(page, state)
        }
    val header = listOf(heading(columns(page?.title ?: "A question", "", width)))
    Page(header, lines, state.cursor, width, scope.height)
}

private fun PlaceScope.questionLines(
    page: QuestionPage,
    state: QuestionState,
): List<Line> =
    buildList {
        val width = this@questionLines.width
        wrap(page.intro, width).filter { it.isNotEmpty() }.forEach { add(Line(it)) }
        wrap(page.meanwhile, width).filter { it.isNotEmpty() }.forEach { add(note(it)) }
        comparison(page, width)
        if (page.said.isNotEmpty()) {
            add(heading(page.saidTitle))
            page.said.forEachIndexed { index, said ->
                val left = listOf(said.source, said.date, said.words).filter(String::isNotEmpty).joinToString(" · ")
                val right = said.amounts.joinToString("  ")
                val opens = said.opens
                add(Line(columns("  $left", right, width), key = "said $index", open = opens?.let { { session.open(it) } }))
            }
            if (page.more > 0) offer(this@questionLines, "Show more of ${page.more}", writes = false) { state.payments += PAYMENTS_MORE }
        }
        val next = {
            session.back()
            page.next?.let { session.open(it) }
            Unit
        }

        fun answer(answer: Answer) = act { settle(pages.toDo.answer(answer, page.said.map { it.transaction })) { next() } }
        page.split?.let { splitLines(this@questionLines, it, state) }
        val gap = page.gap
        if (gap != null) {
            gapLines(this@questionLines, gap, state, ::answer)
        } else if (page.answers.isNotEmpty()) {
            add(heading("Answers"))
            page.answers.forEachIndexed { index, offered ->
                val label = listOf(offered.label, offered.detail).filter(String::isNotEmpty).joinToString(" · ")
                offer(this@questionLines, label, "answer $index") { answer(offered) }
            }
        }
        if (page.pairs.isNotEmpty()) {
            add(heading("Pairs"))
            page.pairs.forEach { pair ->
                add(
                    tick(
                        "${pair.date} · ${pair.amount} · ${pair.words}",
                        pair.records !in state.unticked,
                        key = "pair ${pair.records}",
                        indent = "  ",
                    ) { on -> state.unticked = if (on) state.unticked - setOf(pair.records) else state.unticked + setOf(pair.records) },
                )
            }
            val ticked = page.pairs.indices.filterTo(mutableSetOf()) { page.pairs[it].records !in state.unticked }
            val yes = pages.toDo.pairsAnswer(page.pairs, ticked)
            if (yes != null) offer(this@questionLines, yes.label) { answer(yes) }
            offer(this@questionLines, "No, none of them is") { answer(pages.toDo.noPairs(page.pairs)) }
        }
        page.files?.let { fileLines(this@questionLines, it, state) }
        page.retry?.let { strategy ->
            offer(this@questionLines, "Try again") {
                pages.runs.download(strategies = setOf(strategy))
                session.goTo(Place.SOURCES)
            }
        }
        page.form?.let { form -> offer(this@questionLines, "Something else …") { session.open(form) } }
        page.new?.let { new ->
            add(field(new.label, state.name) { state.name = it })
            pages.toDo.newAnswer(new, state.name)?.let { made -> offer(this@questionLines, "Add it") { answer(made) } }
        }
        page.leads.forEach { lead -> offer(this@questionLines, lead.label, writes = false) { session.goTo(lead.place) } }
        putOffLines(this@questionLines, page, next)
    }

private fun MutableList<Line>.comparison(
    page: QuestionPage,
    width: Int,
) {
    val comparison = page.comparison ?: return

    fun side(
        title: String,
        side: JoinSide,
    ) {
        add(heading("$title: ${side.source}"))
        add(Line(columns("  ${side.date} · ${side.account}", side.amount.toString(), width)))
        listOf("Other side" to side.otherSide, "Says" to side.description)
            .filter { it.second.isNotEmpty() }
            .forEach { add(note("  ${it.first}: ${it.second}")) }
        side.more.forEach { add(note("  $it")) }
    }
    side("One", comparison.first)
    side("The other", comparison.second)
    listOf(comparison.datesApart, comparison.amountsApart).filter(String::isNotEmpty).forEach { add(note(it)) }
    comparison.remarks.forEach { add(note(it)) }
}

private fun MutableList<Line>.fileLines(
    scope: PlaceScope,
    choice: FileChoice,
    state: QuestionState,
) {
    if (choice.folder != null) {
        choice.files.forEach { add(note("  ${it.substringAfterLast('/')}")) }
        add(note(choice.scope()))
    }
    add(
        scope.choiceField("It is for", state.files?.name ?: "choose", choice.accounts.map { it to it.name }, state.files) {
            state.files = it
        },
    )
    val account = state.files ?: return
    val runs = scope.pages.runs
    val folder = choice.folder

    fun read(directory: String?) {
        val source = choice.source
        if (source != null) {
            runs.readFileFor(source, account.name)
        } else if (folder != null) {
            runs.readFolderFor(folder, choice.files.toSet(), account.id to account.name, directory)
        }
        scope.session.goTo(Place.SOURCES)
    }
    val these = if (choice.files.size == 1) "Use it for this file only" else "Use it for these ${choice.files.size} files only"
    offer(scope, these) { read(null) }
    if (folder != null) offer(scope, "Use it for everything in ${choice.where}, also later files") { read(choice.directory) }
}

private fun MutableList<Line>.splitLines(
    scope: PlaceScope,
    split: SplitForm,
    state: QuestionState,
) {
    if (!(state.splitOpen ?: split.open)) {
        offer(scope, "Only some of these are one account …") { state.splitOpen = true }
        return
    }
    add(heading("Give some of them to an account"))
    split.groups.forEach { group ->
        add(
            tick(
                "${group.label} (${group.lines.size})",
                state.splitTicked.containsAll(group.lines),
                key = "group ${group.label}",
                indent = "  ",
            ) { on -> state.splitTicked = if (on) state.splitTicked + group.lines else state.splitTicked - group.lines },
        )
    }
    split.lines.take(state.splitShown).forEach { line ->
        add(
            tick(
                "${line.date} · ${line.amount} · ${line.words}",
                line.line in state.splitTicked,
                key = "split ${line.line}",
                indent = "    ",
            ) { on -> state.splitTicked = if (on) state.splitTicked + line.line else state.splitTicked - line.line },
        )
    }
    if (split.lines.size > state.splitShown) {
        offer(scope, "Show more of ${split.lines.size - state.splitShown}", writes = false) { state.splitShown += SPLIT }
    }
    val accounts = listOf<Pair<Pick?, String>>(null to "a new account") + split.accounts.map { it to it.name }
    add(
        scope.choiceField("Those ticked are", state.splitAccount?.name ?: "choose", accounts, state.splitAccount) {
            state.splitAccount = it
        },
    )
    if (state.splitAccount == null) add(scope.field("Or the name of a new account", state.splitName) { state.splitName = it })
    val given = scope.pages.toDo.splitAnswer(split, state.splitTicked, state.splitAccount, state.splitName) ?: return
    val shown = split.lines.filter { it.line in state.splitTicked }.map { it.transaction }
    // Unlike other answers, this one leaves the question open for the payments that are left.
    offer(scope, given.label) { scope.act { scope.settle(scope.pages.toDo.answer(given, shown)) } }
}

private fun MutableList<Line>.gapLines(
    scope: PlaceScope,
    gap: GapForm,
    state: QuestionState,
    answer: (Answer) -> Unit,
) {
    if (!state.accountChosen) {
        state.account = gap.last
        state.accountChosen = true
    }
    val symbol =
        state.asset?.name ?: gap.assets
            .firstOrNull { it.id == gap.sentAsset }
            ?.name
            .orEmpty()
    add(heading("What is missing: ${gap.name.lowercase()}"))
    gap.lines.forEach { line ->
        add(Line(columns("  ${line.date} sent", line.sent.toString(), scope.width), key = "sent ${line.record}"))
        add(
            scope.field("    The ${gap.name.lowercase()} in $symbol", state.typed[line.record].orEmpty(), key = "gap ${line.record}") {
                state.typed[line.record] = it
            },
        )
        line.suggestion?.let { offered -> offer(scope, offered.label, "suggestion ${line.record}") { answer(offered) } }
    }
    if (!gap.part) {
        val assets = gap.assets.filter { it.id != gap.sentAsset }
        add(scope.choiceField("Asset", state.asset?.name ?: "choose", assets.map { it to it.name }, state.asset) { state.asset = it })
    }
    val none = if (gap.part) "The fee account" else "The same account"
    val accounts = listOf<Pair<Pick?, String>>(null to none) + gap.accounts.map { it to it.name }
    add(
        scope.choiceField(if (gap.part) "It goes to" else "Received by", state.account?.name ?: none, accounts, state.account) {
            state.account = it
        },
    )
    scope.pages.toDo.typedAnswer(gap, state.typed, state.account?.id, state.asset?.id)?.let { typed ->
        offer(scope, "Save ${typed.decisions.size}") { answer(typed) }
    }
    offer(scope, "None had one") { answer(scope.pages.toDo.nothingMissing(gap)) }
}

private fun MutableList<Line>.putOffLines(
    scope: PlaceScope,
    page: QuestionPage,
    next: () -> Unit,
) {
    val pages = scope.pages.toDo
    val until = page.putOffUntil

    fun change(work: suspend () -> Unit) = scope.act { work() }
    add(heading("Put off"))
    if (until != null) {
        add(note("Put off until $until"))
        offer(scope, "Ask again now") { change { pages.askAgain(page.ref) } }
        return
    }
    PutOff.entries.forEach { length ->
        offer(scope, length.label) {
            change {
                pages.putOff(page.ref, length)
                next()
            }
        }
    }
    offer(scope, "Until a date") {
        scope.ask("Put off until (YYYY-MM-DD)") { typed ->
            val day = requireNotNull(pages.putOffDay(typed)) { "Not a day after today" }
            pages.putOffUntil(page.ref, day)
            next()
        }
    }
}

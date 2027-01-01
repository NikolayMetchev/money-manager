package com.moneymanager.tui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.jakewharton.mosaic.ui.Color
import com.moneymanager.importengineapi.AnswerAccount
import com.moneymanager.presenter.accounts.AccountRef
import com.moneymanager.presenter.checks.AGREEING_PART
import com.moneymanager.presenter.checks.AccountPick
import com.moneymanager.presenter.checks.BETWEEN_PART
import com.moneymanager.presenter.checks.BalanceShown
import com.moneymanager.presenter.checks.BreakRow
import com.moneymanager.presenter.checks.BreakView
import com.moneymanager.presenter.checks.BucketKey
import com.moneymanager.presenter.checks.CheckPart
import com.moneymanager.presenter.checks.ComparisonBucket
import com.moneymanager.presenter.checks.ComparisonFilter
import com.moneymanager.presenter.checks.ComparisonPage
import com.moneymanager.presenter.checks.EventPage
import com.moneymanager.presenter.checks.EventRow
import com.moneymanager.presenter.checks.NEAR_DAYS
import com.moneymanager.presenter.checks.NearLine
import com.moneymanager.presenter.checks.OwnCheckRef
import com.moneymanager.presenter.checks.RowDeed
import com.moneymanager.presenter.checks.StatedBalance
import com.moneymanager.presenter.checks.UncheckedRef
import com.moneymanager.presenter.checks.filterOffers
import com.moneymanager.presenter.checks.filterSays
import com.moneymanager.presenter.checks.headline
import com.moneymanager.presenter.checks.missingFee
import com.moneymanager.presenter.checks.selectionSays
import com.moneymanager.presenter.core.BalanceCheckRef
import com.moneymanager.presenter.core.ComparedEventRef
import com.moneymanager.presenter.core.ComparisonRef
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.core.TransactionRef
import com.moneymanager.presenter.core.filteredPeople
import com.moneymanager.presenter.imports.ComparisonFilesRef
import com.moneymanager.presenter.imports.SourceRef
import com.moneymanager.presenter.parts.Standing
import com.moneymanager.presenter.transactions.AddPaymentRef
import com.moneymanager.presenter.why.SourcePlaceRef

internal val CHECKS_KEYS =
    listOf(
        KeyBinding("Enter", "Open the line, or unfold it"),
        KeyBinding("p", "Filter by person"),
    )

private const val WIDER_DAYS = 14
private const val MORE_ROWS = 50

internal class ChecksState {
    var unfolded by mutableStateOf(emptySet<String>())
    val balanceShown = mutableMapOf<BalanceCheckRef, BalanceShown>()
    var shownChanged by mutableStateOf(0)
    val comparisons = mutableMapOf<String, ComparisonState>()
    val events = mutableMapOf<ComparedEventRef, EventState>()

    fun toggle(key: String) {
        unfolded = if (key in unfolded) unfolded - key else unfolded + key
    }
}

internal class ComparisonState {
    var filter by mutableStateOf(ComparisonFilter())
    var limits by mutableStateOf(emptyMap<BucketKey, Int>())
    var open by mutableStateOf(setOf(ComparisonBucket.ONLY_THEIRS.name))

    fun toggle(key: String) {
        open = if (key in open) open - key else open + key
    }
}

internal class EventState {
    var days by mutableStateOf(NEAR_DAYS)
    var allAssets by mutableStateOf(false)
    var ticked by mutableStateOf(emptySet<Long>())
    var accounts by mutableStateOf(emptyMap<Long, Long>())
}

private fun PlaceScope.people(): suspend () -> Set<Long> {
    val chosen = pages.chosenPeople
    return { filteredPeople(chosen, pages.people.people()) }
}

@Composable
internal fun ChecksPlace(scope: PlaceScope) {
    val pages = scope.pages
    val chosen = pages.chosenPeople
    val people = scope.people()
    val balances = read(pages.ledger, chosen) { pages.checks.balances(people()) }
    val comparisons = read(pages.ledger, chosen) { pages.checks.comparisons(people()) }
    val totals = read(pages.ledger) { pages.checks.totals() }
    val own =
        pages.ownCheck.found
            .collectAsState()
            .value
    val parts = listOfNotNull(balances.value?.part, comparisons.value, totals.value)
    val waiting = parts.size < 3
    val unchecked = balances.value?.unchecked ?: 0
    val lines =
        buildList {
            if (!waiting) add(Line(headline(parts)))
            own?.let {
                add(Line("The app's own check found something", key = "own", color = ALERT, open = { scope.session.open(OwnCheckRef) }))
            }
            if (!waiting && parts.all { it.lines.isEmpty() } && unchecked == 0) {
                add(
                    note(
                        "Nothing states a balance yet, and there is no comparison. A statement that reads balances gives the " +
                            "first, and an export of a program such as Koinly the second.",
                    ),
                )
            }
            section(scope, "Statement balances", balances.value?.part, balances.failure)
            if (unchecked > 0) {
                val words = if (unchecked == 1) "1 account has" else "$unchecked accounts have"
                add(Line("$words nothing to check", key = "unchecked", open = { scope.session.open(UncheckedRef) }))
            }
            section(scope, "Comparisons", comparisons.value, comparisons.failure)
            section(scope, "Pay", totals.value, totals.failure)
        }
    Page(listOf(heading("Checks")), lines, scope.session.cursor(Place.CHECKS), scope.width, scope.height) { event ->
        if (event.key == "p") scope.pickPeople()
        event.key == "p"
    }
}

private fun MutableList<Line>.section(
    scope: PlaceScope,
    title: String,
    part: CheckPart?,
    failure: String?,
) {
    if (part == null) {
        add(heading(title))
        add(note(failure ?: "Comparing…"))
        return
    }
    if (part.lines.isEmpty()) return
    add(heading(title))
    val state = scope.session.checksState
    part.differing.forEach { checkLine(scope, title, it.title, it.about, it.says, it.ref) }
    if (part.agreeing.isNotEmpty()) {
        val words = if (part.agreeing.size == 1) "1 agrees" else "${part.agreeing.size} agree"
        val open = "agree $title" in state.unfolded
        add(Line("  ${if (open) "▾" else "▸"} $words", key = "agree $title", open = { state.toggle("agree $title") }))
        if (open) part.agreeing.forEach { checkLine(scope, title, it.title, it.about, it.says, it.ref) }
    }
}

private fun MutableList<Line>.checkLine(
    scope: PlaceScope,
    section: String,
    title: String,
    about: String,
    says: String,
    ref: PageRef?,
) = add(
    Line(
        columns("  ${if (says.isEmpty()) "" else "✗ "}$title · $about", says, scope.width),
        key = "$section $title $ref",
        color = if (says.isEmpty()) Color.Unspecified else ALERT,
        open = ref?.let { { scope.session.open(it) } },
    ),
)

@Composable
internal fun UncheckedPlace(scope: PlaceScope) {
    val chosen = scope.pages.chosenPeople
    val people = scope.people()
    val read = read(scope.pages.ledger, chosen) { scope.pages.checks.unchecked(people()) }
    val lines =
        read.value?.map { line ->
            Line("  ${line.title} · ${line.about}", key = line.title, open = line.ref?.let { { scope.session.open(it) } })
        } ?: waitingLines(read)
    Page(listOf(heading("Nothing to check")), lines, scope.session.cursor(UncheckedRef), scope.width, scope.height)
}

@Composable
internal fun OwnCheckPlace(scope: PlaceScope) {
    val found =
        scope.pages.ownCheck.found
            .collectAsState()
            .value
    val lines =
        buildList {
            if (found == null) {
                add(note("Nothing was found"))
            } else {
                found.says.forEach { add(Line(it)) }
                found.problems.forEachIndexed { index, problem ->
                    add(
                        Line(
                            "  ${problem.kind}  ${problem.about}",
                            key = "problem $index",
                            open = problem.ref?.let { { scope.session.open(it) } },
                        ),
                    )
                }
                add(heading("Report"))
                found.report.lines().forEach { add(note(it)) }
            }
        }
    Page(listOf(heading("The app's check of itself")), lines, scope.session.cursor(OwnCheckRef), scope.width, scope.height)
}

@Composable
internal fun BalancePlace(
    scope: PlaceScope,
    ref: BalanceCheckRef,
) {
    val state = scope.session.checksState
    val shown = state.balanceShown[ref] ?: BalanceShown()
    val read = read(scope.pages.ledger, ref, state.shownChanged) { scope.pages.checks.balance(ref, shown) }
    val page = read.value

    fun show(to: BalanceShown) {
        state.balanceShown[ref] = to
        state.shownChanged++
    }
    val lines =
        if (page == null) {
            waitingLines(read)
        } else {
            buildList {
                page.verdict.forEach { add(Line(it.says, color = if (it.standing == Standing.AGREES) Color.Unspecified else ALERT)) }
                page.account?.let { account ->
                    add(Line("See the account", key = "account", open = { scope.session.open(AccountRef(account)) }))
                }
                page.breaks.forEach { broken -> breakLines(scope, broken, shown, ::show) }
                if (page.agreeingCount >
                    0
                ) {
                    add(heading("${if (page.unreconciled) "Unreconciled" else "Agreeing"} statements (${page.agreeingCount})"))
                }
                page.agreeing.forEach { statedLine(scope, "agreeing", it) }
                val left = page.agreeingCount - page.agreeing.size
                if (left > 0) {
                    add(Line("$left older ones", key = "older", open = { show(shown.copy(agreeing = shown.agreeing + AGREEING_PART)) }))
                }
            }
        }
    Page(listOf(heading(page?.title ?: ref.asset)), lines, scope.session.cursor(ref), scope.width, scope.height)
}

private fun MutableList<Line>.statedLine(
    scope: PlaceScope,
    key: String,
    stated: StatedBalance,
) {
    add(
        Line(columns("  ${stated.title}", stated.balance.number, scope.width), key = "$key ${stated.title} ${stated.line}", open = {
            stated.line?.let { scope.session.open(SourcePlaceRef(null, it)) }
        }),
    )
    val line = stated.line
    if (line != null && stated.typed != null) {
        offer(scope, "Correct this balance", "correct $key $line") {
            scope.ask("The balance it states", stated.typed.orEmpty()) { typed ->
                scope.settle(scope.pages.checks.correctBalance(line, typed))
            }
        }
    }
}

private fun MutableList<Line>.breakLines(
    scope: PlaceScope,
    broken: BreakView,
    shown: BalanceShown,
    show: (BalanceShown) -> Unit,
) {
    add(heading("${broken.says}, between ${broken.from.title} and ${broken.to.title}"))
    statedLine(scope, "from ${broken.key}", broken.from)

    fun row(row: BreakRow) =
        add(
            Line(
                columns("    ${row.date} ${row.description}", "${row.amount.number}  ${row.after}", scope.width),
                key = "row ${row.leg}",
                open = { scope.session.open(TransactionRef(row.transaction, row.leg)) },
            ),
        )
    broken.rows.forEach(::row)
    if (broken.between > 0) {
        add(
            Line("    ${broken.between} more between them", key = "more ${broken.key}", open = {
                show(shown.copy(between = shown.between + (broken.key to (shown.between[broken.key] ?: 0) + BETWEEN_PART)))
            }),
        )
    }
    broken.last.forEach(::row)
    statedLine(scope, "to ${broken.key}", broken.to)
    broken.findings.forEachIndexed { index, finding ->
        add(
            Line(
                "  ${finding.says}",
                key = "finding ${broken.key} $index",
                color = ALERT,
                open = finding.ref?.let { { scope.session.open(it) } },
            ),
        )
    }
    broken.add?.let { form -> offer(scope, "Add a payment", "add ${broken.key}") { scope.session.open(AddPaymentRef(form)) } }
    add(Line("  Add a file", key = "file ${broken.key}", open = { scope.session.goTo(Place.SOURCES) }))
}

@Composable
internal fun ComparisonPlace(
    scope: PlaceScope,
    ref: ComparisonRef,
) {
    val pages = scope.pages
    val state =
        scope.session.checksState.comparisons
            .getOrPut(ref.comparison) { ComparisonState() }
    val chosen = pages.chosenPeople
    val people = scope.people()
    val filter = state.filter
    val open = state.open
    val limits = state.limits
    val read =
        read(pages.ledger, ref, chosen, filter, open, limits) {
            val page = pages.checks.comparison(ref.comparison, people(), filter)
            val keys =
                page?.buckets.orEmpty().flatMap { view ->
                    val name = view.key.bucket.name
                    when {
                        name !in open -> {
                            emptyList()
                        }

                        view.groups.isEmpty() -> {
                            listOf(view.key)
                        }

                        else -> {
                            view.groups
                                .filter { "$name ${it.account}" in open }
                                .flatMap { it.months }
                                .map { it.key }
                                .filter { it.says() in open }
                        }
                    }
                }
            page to keys.associateWith { pages.checks.rows(ref.comparison, people(), it, limits[it] ?: MORE_ROWS, filter) }
        }
    val value = read.value
    val page = value?.first
    val lines =
        if (value == null || page == null) {
            if (value != null) listOf(note("This comparison is gone")) else waitingLines(read)
        } else {
            scope.comparisonLines(page, state, value.second)
        }
    Page(listOf(heading(ref.comparison)), lines, scope.session.cursor(ref), scope.width, scope.height) { event ->
        if (event.key == "p") scope.pickPeople()
        event.key == "p"
    }
}

private fun BucketKey.says(): String = "${bucket.name} $account $month"

private fun PlaceScope.comparisonLines(
    page: ComparisonPage,
    state: ComparisonState,
    rows: Map<BucketKey, List<EventRow>>,
): List<Line> =
    buildList {
        val scope = this@comparisonLines
        val checks = pages.checks
        add(note(page.says + if (page.covered.isEmpty()) "" else " · ${page.covered}"))
        page.sources.firstOrNull()?.let { first ->
            add(
                Line(if (page.files == 1) "1 file" else "${page.files} files", key = "files", open = {
                    session.open(if (page.sources.size == 1) SourceRef(first) else ComparisonFilesRef(page.comparison))
                }),
            )
        }
        whoseLines(scope, page)

        add(heading("Narrow"))
        filterSays(state.filter, page.accounts, page.assets).forEachIndexed { index, offered ->
            add(Line("  ${offered.label} (take it away)", key = "filtered $index", open = { state.filter = offered.filter }))
        }

        fun choose(
            title: String,
            picks: List<AccountPick>,
            apply: (Long) -> Unit,
        ) = add(Line("  $title …", key = "pick $title", open = { pickOne(title, picks.map { it.id to it.name }, null, apply = apply) }))
        choose("Account", page.accounts) { state.filter = state.filter.copy(account = it) }
        choose("Asset", page.assets) { state.filter = state.filter.copy(asset = it) }
        add(
            Line("  Date or amount …", key = "bound", open = {
                ask("Date or amount") { typed ->
                    val offers = filterOffers(state.filter, typed, pages.currentDay())
                    if (offers.isEmpty()) {
                        prompter.warn("That is neither a date nor an amount")
                    } else {
                        pickOne("Narrow to", offers.map { it.filter to it.label }, null) { state.filter = it }
                    }
                }
            }),
        )

        fun many(
            which: String,
            records: List<Long>,
            key: String,
        ) {
            offer(scope, "Ignore ${records.size} $which", "ignore $key") { act { settle(checks.ignore(records)) } }
            offer(scope, "Count ${records.size} $which", "count $key") { countMany(page, records) }
        }

        fun eventRows(
            key: BucketKey,
            count: Int,
        ) {
            val shown = rows[key] ?: return
            shown.forEach { row -> eventRow(scope, key, row) }
            if (count > shown.size) {
                add(
                    Line("      ${count - shown.size} more", key = "more ${key.says()}", open = {
                        state.limits += (key to (state.limits[key] ?: MORE_ROWS) + MORE_ROWS)
                    }),
                )
            }
        }

        fun fold(
            key: String,
            words: String,
            indent: String,
        ): Boolean {
            val open = key in state.open
            add(Line("$indent${if (open) "▾" else "▸"} $words", key = key, open = { state.toggle(key) }))
            return open
        }
        page.buckets.forEach { view ->
            val name = view.key.bucket.name
            if (!fold(name, "${view.key.bucket.title} (${view.count})", "")) return@forEach
            view.notes.forEach { add(note("  $it")) }
            if (view.groups.isEmpty()) {
                eventRows(view.key, view.count)
            } else {
                val all = view.groups.flatMap { group -> group.months.flatMap { it.records } }
                if (view.groups.size > 1 && all.size > 1) many("of these", all, name)
                view.groups.forEach { group ->
                    val groupKey = "$name ${group.account}"
                    if (fold(groupKey, "${group.title} (${group.count})", "  ")) {
                        val inGroup = group.months.flatMap { it.records }
                        if (group.months.size > 1 && inGroup.size > 1) many("of these", inGroup, groupKey)
                        group.months.forEach { month ->
                            if (fold(month.key.says(), "${month.title} (${month.count})", "    ")) {
                                if (month.records.size > 1) many("of these", month.records, month.key.says())
                                eventRows(month.key, month.count)
                            }
                        }
                    }
                }
            }
        }
        if (page.links.isNotEmpty() && fold("links", "Accounts (${page.links.size})", "")) {
            page.links.forEachIndexed { index, link ->
                add(Line("  ${link.name}: ${link.account ?: "None of ours"}, ${link.says}", key = "link $index"))
                if (link.decisions.isNotEmpty()) {
                    offer(scope, "Undo", "unlink $index") { act { settle(checks.undo(link.decisions)) } }
                }
            }
        }
    }

private fun MutableList<Line>.whoseLines(
    scope: PlaceScope,
    page: ComparisonPage,
) {
    if (page.whose.isEmpty()) return
    val checks = scope.pages.checks

    fun link(links: Map<String, AnswerAccount>) = scope.act { scope.settle(checks.link(page.comparison, links)) }
    add(heading("Whose are these? (${page.whose.size})"))
    val suggested = page.whose.filter { it.suggested != null }
    if (suggested.size > 1) {
        offer(scope, "Yes to all ${suggested.size}") {
            link(suggested.mapNotNull { whose -> whose.suggested?.let { whose.name to AnswerAccount.Known(it.id) } }.toMap())
        }
    }
    if (page.whose.size > 1) {
        offer(scope, "Make an account for each of the ${page.whose.size}") {
            link(page.whose.associate { it.name to AnswerAccount.New(it.name) })
        }
    }
    page.whose.forEachIndexed { index, whose ->
        val events = if (whose.events == 1) "1 event waits" else "${whose.events} events wait"
        add(Line("  ${whose.name} · $events", key = "whose $index"))
        whose.suggested?.let { pick ->
            offer(scope, "${pick.name}? Yes", "yes $index") { link(mapOf(whose.name to AnswerAccount.Known(pick.id))) }
        }
        offer(scope, "Choose", "choose $index") {
            scope.pickOne(whose.name, page.accounts.map { it.id to it.name }, null) { link(mapOf(whose.name to AnswerAccount.Known(it))) }
        }
        offer(scope, "A new one", "new $index") { link(mapOf(whose.name to AnswerAccount.New(whose.name))) }
        offer(scope, "None of ours", "none $index") {
            scope.act { scope.settle(checks.noneOfOurs(page.comparison, whose.name)) }
        }
    }
}

private fun MutableList<Line>.eventRow(
    scope: PlaceScope,
    key: BucketKey,
    row: EventRow,
) {
    val checks = scope.pages.checks
    add(
        Line(
            columns("      ${row.title} · ${row.about}", row.amounts.joinToString("  ") { it.number }, scope.width),
            key = "event ${key.says()} ${row.key}",
            open = row.ref?.let { { scope.session.open(it) } },
        ),
    )
    if (row.note.isNotEmpty()) add(note("        ${row.note}"))
    row.deeds.forEachIndexed { index, deed ->
        val label =
            when (deed) {
                is RowDeed.ItsRight -> "It's right"
                is RowDeed.NotTheSame -> "Not the same"
                is RowDeed.Undo -> "Undo"
            }
        offer(scope, label, "deed ${row.key} $index") {
            scope.act {
                scope.settle(
                    when (deed) {
                        is RowDeed.ItsRight -> checks.sameEvent(deed.records, deed.transactions, true)
                        is RowDeed.NotTheSame -> checks.sameEvent(deed.records, deed.transactions, false)
                        is RowDeed.Undo -> checks.undo(deed.decisions)
                    },
                )
            }
        }
    }
}

/** Asks where the other side went, once for each account that isn't linked, and counts them. */
private fun PlaceScope.countMany(
    page: ComparisonPage,
    records: List<Long>,
) = act {
    val chosen = pages.chosenPeople
    val plan = pages.checks.countPlan(page.comparison, filteredPeople(chosen, pages.people.people()), records)
    plan.cannot.forEach { prompter.warn("Can't be counted: $it") }
    if (plan.countable.isEmpty()) return@act
    askSides(plan.unlinked.map { it.theirs to it.lines }, plan.accounts, emptyMap(), plan.countable)
}

private fun PlaceScope.askSides(
    left: List<Pair<String, List<Long>>>,
    accounts: List<AccountPick>,
    chosen: Map<Long, Long>,
    countable: List<Long>,
) {
    val next = left.firstOrNull()
    if (next == null) {
        act { settle(pages.checks.count(countable, chosen)) }
        return
    }
    val [theirs, lines] = next
    pickOne("Where did the other side go? $theirs", accounts.map { it.id to it.name }, null) { account ->
        askSides(left.drop(1), accounts, chosen + lines.associateWith { account }, countable)
    }
}

@Composable
internal fun EventPlace(
    scope: PlaceScope,
    ref: ComparedEventRef,
) {
    val state =
        scope.session.checksState.events
            .getOrPut(ref) { EventState() }
    val chosen = scope.pages.chosenPeople
    val people = scope.people()
    val days = state.days
    val all = state.allAssets
    val read =
        read(scope.pages.ledger, ref, chosen, days, all) {
            scope.pages.checks.event(ref.comparison, ref.record, people(), days, all)
        }
    val page = read.value
    val lines = if (page == null) waitingLines(read) else scope.eventLines(page, state)
    Page(listOf(heading(page?.title ?: "Theirs")), lines, scope.session.cursor(ref), scope.width, scope.height)
}

private fun PlaceScope.eventLines(
    page: EventPage,
    state: EventState,
): List<Line> =
    buildList {
        val scope = this@eventLines
        val checks = pages.checks
        add(note(page.says))
        page.lines.forEachIndexed { index, row ->
            add(
                Line(
                    columns("  ${row.title} · ${row.about}", row.amounts.joinToString("  ") { it.number }, width),
                    key = "line $index",
                    open = row.ref?.let { { session.open(it) } },
                ),
            )
        }
        page.uncovered?.let { add(note(it)) }
        page.said.forEachIndexed { index, said ->
            add(Line(said.words))
            offer(scope, "Undo", "undo $index") { act { settle(checks.undo(said.decisions)) } }
        }
        if (page.missing.isNotEmpty() || page.near.isNotEmpty()) {
            add(heading("Ours, up to ${if (state.days == 1) "1 day" else "${state.days} days"} from it"))
            add(tick("Up to $WIDER_DAYS days", state.days == WIDER_DAYS, key = "wider") { state.days = if (it) WIDER_DAYS else NEAR_DAYS })
            add(tick("Every asset", state.allAssets, key = "all assets") { state.allAssets = it })
            if (page.near.isEmpty()) add(note("Nothing of ours is near it"))
            page.near.forEach { near -> nearLine(scope, near, state) }
        }
        if (page.ignorable || page.countable) {
            val selected = page.near.filter { it.transaction in state.ticked }
            selectionSays(page, selected).takeIf(String::isNotEmpty)?.let { add(Line(it)) }
            missingFee(page, selected)?.let { form -> offer(scope, "Add the fee") { session.open(AddPaymentRef(form)) } }
            if (selected.isNotEmpty()) {
                offer(scope, "These are the same") {
                    act {
                        settle(checks.sameEvent(listOf(page.record), selected.map { it.transaction }.distinct(), true)) {
                            state.ticked = emptySet()
                        }
                    }
                }
            }
            if (page.countable) {
                page.unlinked.forEach { line ->
                    add(
                        choiceField(
                            "Where did the other side go? ${line.words}",
                            page.accounts.firstOrNull { it.id == state.accounts[line.line] }?.name ?: "choose",
                            page.accounts.map { it.id to it.name },
                            state.accounts[line.line],
                            key = "unlinked ${line.line}",
                        ) { state.accounts += (line.line to it) },
                    )
                }
                if (page.unlinked.all { it.line in state.accounts }) {
                    offer(scope, "Count it") { act { settle(checks.count(listOf(page.record), state.accounts)) } }
                }
            }
            if (page.ignorable) offer(scope, "Ignore it") { act { settle(checks.ignore(listOf(page.record))) } }
            if (page.partly) add(note("A part agrees already, so counting it would not add what is missing"))
        }
    }

private fun MutableList<Line>.nearLine(
    scope: PlaceScope,
    near: NearLine,
    state: EventState,
) {
    val about = listOfNotNull(near.account, near.partner).joinToString(" · ")
    val mark = if (near.transaction in state.ticked) "[x]" else "[ ]"
    add(
        Line(
            columns("  $mark ${near.date} ${near.description} · $about", near.amount.number, scope.width),
            key = "near ${near.leg}",
            open = {
                if (!near.locked) {
                    state.ticked =
                        if (near.transaction in state.ticked) state.ticked - near.transaction else state.ticked + near.transaction
                }
            },
        ),
    )
    add(Line("      See it", key = "see ${near.leg}", open = { scope.session.open(TransactionRef(near.transaction, near.leg)) }))
    if (near.locked) add(note("      A person paired it, which has to be undone first"))
}

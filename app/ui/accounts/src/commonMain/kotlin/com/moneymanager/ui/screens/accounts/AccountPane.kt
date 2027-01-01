package com.moneymanager.ui.screens.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.accounts.AboutLine
import com.moneymanager.presenter.accounts.AccountPage
import com.moneymanager.presenter.accounts.AccountRef
import com.moneymanager.presenter.accounts.AccountsPages
import com.moneymanager.presenter.accounts.MergeRef
import com.moneymanager.presenter.accounts.OrderChoice
import com.moneymanager.presenter.accounts.OrderRef
import com.moneymanager.presenter.accounts.OrderRow
import com.moneymanager.presenter.accounts.Payment
import com.moneymanager.presenter.accounts.PaymentFilter
import com.moneymanager.presenter.accounts.PaymentWindow
import com.moneymanager.presenter.accounts.Remedy
import com.moneymanager.presenter.accounts.Said
import com.moneymanager.presenter.accounts.removeTyped
import com.moneymanager.presenter.accounts.reviewOpening
import com.moneymanager.presenter.core.AccountQuestionsRef
import com.moneymanager.presenter.core.BalanceCheckRef
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.imports.Runs
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.VerdictLine
import com.moneymanager.presenter.parts.dayText
import com.moneymanager.presenter.parts.typedDate
import com.moneymanager.ui.components.Answer
import com.moneymanager.ui.components.Asking
import com.moneymanager.ui.components.Choices
import com.moneymanager.ui.components.DateRangeButton
import com.moneymanager.ui.components.DateWhileScrolling
import com.moneymanager.ui.components.DetailPage
import com.moneymanager.ui.components.Empty
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.PickerButton
import com.moneymanager.ui.components.PickerRow
import com.moneymanager.ui.components.PickerRows
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.TextInput
import com.moneymanager.ui.components.rememberAsking
import com.moneymanager.ui.foundation.PageRead
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent
import com.moneymanager.ui.screens.why.EntityEvidence
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.todayIn
import kotlin.time.Clock

/** How many orders are listed. */
private const val ORDERS_SHOWN = 200

/** How much of a date and time is its day. */
private const val DAY_LENGTH = 10

private enum class Tab(
    val label: String,
) {
    TRANSACTIONS("Transactions"),
    ORDERS("Orders"),
    ABOUT("About"),
}

/** What the dialogs of an account's page are about. */
internal enum class Dialog { RENAME, ADD_FACT, OWNER, WORTH }

@Composable
internal fun PaneScope.AccountPane(
    pages: AccountsPages,
    evidence: EntityEvidence,
    ref: AccountRef,
    extras: AccountExtras?,
    runs: Runs,
) {
    val result by readCached("accounts.account", pages, ref) { pages.account(ref.account) }
    val more = extras?.run { actionsOf(ref.account) }.orEmpty()
    val asking = rememberAsking(ref)
    var dialog by remember(ref) { mutableStateOf<Dialog?>(null) }
    var moving by remember(ref) { mutableStateOf<AboutLine?>(null) }
    ReadContent(result) { page ->
        if (page == null) {
            DetailPage("This account is gone", back = back, history = with(evidence) { historyOf(ref.account) })
        } else {
            val addOpening: PaneScope.(Long?) -> Unit = { asset ->
                val title = "Add what ${page.title} held before the first file"
                open(runs.review(title) { pages.reviewOpening(page.account, asset) })
            }
            AccountDetail(pages, evidence, ref, page, asking, more, addOpening, { moving = it }) { dialog = it }
            moving?.let { line -> MoveDialog(pages, page, line, asking) { moving = null } }
            dialog?.let { AccountDialog(pages, page, it, asking, runs) { dialog = null } }
        }
    }
}

@Composable
private fun PaneScope.AccountDetail(
    pages: AccountsPages,
    evidence: EntityEvidence,
    ref: AccountRef,
    page: AccountPage,
    asking: Asking,
    more: List<PageAction>,
    addOpening: PaneScope.(Long?) -> Unit,
    moving: (AboutLine) -> Unit,
    show: (Dialog) -> Unit,
) {
    var tab by rememberSaveable(ref.account) { mutableStateOf(Tab.TRANSACTIONS) }
    var asset by rememberSaveable(ref.account) { mutableStateOf<String?>(null) }
    var words by rememberSaveable(ref.account) { mutableStateOf("") }
    var hideVoided by rememberSaveable(ref.account) { mutableStateOf(false) }
    var from by rememberSaveable(ref.account) { mutableStateOf("") }
    var to by rememberSaveable(ref.account) { mutableStateOf("") }
    val today = remember { Clock.System.todayIn(TimeZoneContext.System.currentTimeZone()) }
    val chosenAsset = page.assets.firstOrNull { it.symbol == asset }
    val filter = PaymentFilter(chosenAsset?.key, typedDate(from, today), typedDate(to, today), words, hideVoided)
    // A list that was narrowed starts at the newest again.
    var older by rememberSaveable(ref, filter.toString()) { mutableStateOf(0) }
    var newer by rememberSaveable(ref, filter.toString()) { mutableStateOf(0) }
    val window = PaymentWindow(older, newer, ref.at.takeIf { filter == PaymentFilter() })
    val charted = chosenAsset ?: page.assets.singleOrNull()
    val payments = readCached("accounts.payments", pages, ref, filter, window) { pages.payments(ref.account, filter, window) }
    val listed = (payments.value as? PageRead.Ready)?.value
    val scrolling = rememberLazyListState()
    val dates = remember(listed) { listed?.lines.orEmpty().associate { it.key to dayText(it.date.take(DAY_LENGTH)) } }
    if (tab == Tab.TRANSACTIONS) {
        OlderAsScrolled(scrolling, listed) { older++ }
        ScrolledTo(scrolling, listed, window.at)
    }
    val chart = readCached("accounts.chart", pages, ref, charted?.key) { charted?.key?.let { pages.chart(ref.account, it) } }
    val about = readCached("accounts.about", pages, ref) { pages.about(ref.account) }
    var choice by rememberSaveable(ref.account) { mutableStateOf(OrderChoice.ALL) }
    val orders = readCached("accounts.orders", pages, ref, choice) { pages.orders(ref.account, choice, ORDERS_SHOWN) }
    val actions =
        listOfNotNull(
            PageAction("Rename", writes = true) { show(Dialog.RENAME) },
            PageAction("Merge", writes = true) { open(MergeRef(page.account)) },
            PageAction("Delete", !asking.busy, writes = true) { asking.ask { pages.delete(listOf(page.account)) } }.takeIf {
                page.deletable
            },
            PageAction("Say what it is worth", writes = true) { show(Dialog.WORTH) }.takeIf { page.ours && page.assets.isNotEmpty() },
        ) + more
    // Fast scrolling goes past too many payments to read their dates.
    DateWhileScrolling(scrolling, { dates[it] }) {
        DetailPage(
            page.title,
            facts = page.facts + listOfNotNull(page.after.ifEmpty { null }.takeIf { page.balances.isNotEmpty() }),
            actions = actions,
            back = back,
            answer =
                if (page.balances.isEmpty()) {
                    null
                } else {
                    { Answer(page.balances) }
                },
            verdict = page.verdict.map { verdictLine(pages, page, it, asking, addOpening, show) },
            // What changed goes with what is said about it: under a long list of payments it would never be reached.
            history = if (tab == Tab.ABOUT) with(evidence) { historyOf(page.account) } else null,
            state = scrolling,
        ) {
            if (page.uncounted > 0) {
                item("uncounted") { TextAction(PageAction("Open To do") { goTo(Place.TO_DO) }) }
            }
            holdingsPart(page.holdings) {
                asset = it
                tab = Tab.TRANSACTIONS
            }
            worthPart(page)
            paidPart(page)
            chartPart(chart)
            item("tabs") {
                val tabs = Tab.entries.filter { it != Tab.ORDERS || page.orders > 0 }
                Choices(tabs, tab, { tab = it }, { it.label }, Modifier.padding(top = 6.dp, bottom = 8.dp))
            }
            when (tab) {
                Tab.TRANSACTIONS -> {
                    item("filters") {
                        Column(Modifier.padding(bottom = 6.dp), Arrangement.spacedBy(6.dp)) {
                            TextInput(words, { words = it }, "Find in these payments")
                            if (page.assets.size > 1) {
                                PickerButton(
                                    chosenAsset?.symbol ?: "Asset",
                                    { query ->
                                        PickerRows(
                                            page.assets
                                                .filter { it.symbol.contains(query, ignoreCase = true) }
                                                .map { option -> PickerRow(option.symbol) { asset = option.symbol } },
                                            listOf(PickerRow("Every asset") { asset = null }),
                                        )
                                    },
                                )
                            }
                            val dates =
                                when {
                                    from.isNotEmpty() && to.isNotEmpty() -> "$from to $to"
                                    from.isNotEmpty() -> "From $from"
                                    to.isNotEmpty() -> "Through $to"
                                    else -> "Dates"
                                }
                            DateRangeButton(dates, filter.from, filter.to) { first, last ->
                                from = first?.toString().orEmpty()
                                to = last?.toString().orEmpty()
                            }
                            if (hideVoided || listed?.lines?.any { it is Payment && it.struck } == true) {
                                val says = if (hideVoided) "Show what didn't happen" else "Hide what didn't happen"
                                TextAction(PageAction(says) { hideVoided = !hideVoided })
                            }
                        }
                    }
                    paymentLines(this@AccountDetail, payments.value, ReadMore({ older++ }, { newer++ }), ref.at)
                }

                Tab.ORDERS -> {
                    orderList(this@AccountDetail, orders, choice) { choice = it }
                }

                Tab.ABOUT -> {
                    aboutPart(this@AccountDetail, pages, about.value, asking, moving) { show(Dialog.ADD_FACT) }
                }
            }
        }
    }
}

private fun PaneScope.verdictLine(
    pages: AccountsPages,
    page: AccountPage,
    said: Said,
    asking: Asking,
    addOpening: PaneScope.(Long?) -> Unit,
    show: (Dialog) -> Unit,
): VerdictLine =
    VerdictLine(
        said.standing,
        said.says,
        actions =
            said.remedies.map { remedy ->
                when (remedy) {
                    is Remedy.Merge -> {
                        PageAction("Merge", writes = true) { open(MergeRef(page.account, remedy.with)) }
                    }

                    is Remedy.NotSame -> {
                        PageAction("They are two", !asking.busy, writes = true) {
                            asking.ask { pages.notSame(page.account, remedy.other) }
                        }
                    }

                    Remedy.SayWhose -> {
                        PageAction("Say whose", writes = true) { show(Dialog.OWNER) }
                    }

                    is Remedy.SeeCheck -> {
                        PageAction("See where") { open(BalanceCheckRef(page.account, remedy.name, remedy.asset)) }
                    }

                    is Remedy.AddOpening -> {
                        PageAction("Add it", writes = true) { addOpening(remedy.form.asset) }
                    }

                    is Remedy.RemoveOpening -> {
                        PageAction("Remove it", !asking.busy, writes = true) { asking.ask { pages.removeTyped(remedy.source) } }
                    }

                    Remedy.SeeToDo -> {
                        PageAction("See in To do") { open(AccountQuestionsRef(page.account)) }
                    }
                }
            },
    )

private fun LazyListScope.orderList(
    scope: PaneScope,
    orders: State<PageRead<List<OrderRow>>>,
    choice: OrderChoice,
    onChoose: (OrderChoice) -> Unit,
) {
    item("order choice") { Choices(OrderChoice.entries.toList(), choice, onChoose, { it.label }) }
    val rows = (orders.value as? PageRead.Ready)?.value.orEmpty()
    if (rows.isEmpty() && orders.value is PageRead.Ready) item("no orders") { Empty("No orders") }
    items(rows.size, { "order ${rows[it].order}" }) { index ->
        val row = rows[index]
        ListRow(
            row.what,
            about =
                listOf(row.placed, row.state, row.limit.prefixed("Limit "), row.filled.prefixed("Filled "))
                    .filter { it.isNotEmpty() }
                    .joinToString("  ·  "),
            chosen = scope.chosen == OrderRef(row.order),
            onClick = { scope.open(OrderRef(row.order)) },
        )
    }
}

private fun String.prefixed(with: String): String = if (isEmpty()) "" else with + this

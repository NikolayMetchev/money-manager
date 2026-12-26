package com.moneymanager.screens.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.pages.accounts.AccountPage
import com.moneymanager.pages.accounts.AccountRef
import com.moneymanager.pages.accounts.AccountsPages
import com.moneymanager.pages.accounts.MergeRef
import com.moneymanager.pages.accounts.OrderChoice
import com.moneymanager.pages.accounts.OrderRef
import com.moneymanager.pages.accounts.OrderRow
import com.moneymanager.pages.accounts.PaymentFilter
import com.moneymanager.pages.accounts.Remedy
import com.moneymanager.pages.accounts.Said
import com.moneymanager.pages.frame.AccountQuestionsRef
import com.moneymanager.pages.frame.BalanceCheckRef
import com.moneymanager.pages.frame.Place
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.parts.VerdictLine
import com.moneymanager.pages.parts.typedDate
import com.moneymanager.screens.frame.PageRead
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.frame.ReadContent
import com.moneymanager.screens.parts.Answer
import com.moneymanager.screens.parts.Asking
import com.moneymanager.screens.parts.Choices
import com.moneymanager.screens.parts.DateInput
import com.moneymanager.screens.parts.DetailPage
import com.moneymanager.screens.parts.Empty
import com.moneymanager.screens.parts.Folded
import com.moneymanager.screens.parts.ListRow
import com.moneymanager.screens.parts.PickerButton
import com.moneymanager.screens.parts.PickerRow
import com.moneymanager.screens.parts.PickerRows
import com.moneymanager.screens.parts.TextAction
import com.moneymanager.screens.parts.rememberAsking
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.todayIn
import kotlin.time.Clock

/** How many payments are read at first, and how many more each time. */
private const val PAGE = 200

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
    ref: AccountRef,
) {
    val result by read(pages, ref) { pages.account(ref.account) }
    val asking = rememberAsking(ref)
    var dialog by remember(ref) { mutableStateOf<Dialog?>(null) }
    ReadContent(result) { page ->
        if (page == null) {
            DetailPage("This account is gone", back = back)
        } else {
            AccountDetail(pages, ref, page, asking) { dialog = it }
            dialog?.let { AccountDialog(pages, page, it, asking) { dialog = null } }
        }
    }
}

@Composable
private fun PaneScope.AccountDetail(
    pages: AccountsPages,
    ref: AccountRef,
    page: AccountPage,
    asking: Asking,
    show: (Dialog) -> Unit,
) {
    var tab by rememberSaveable(ref.account) { mutableStateOf(Tab.TRANSACTIONS) }
    var asset by rememberSaveable(ref.account) { mutableStateOf<String?>(null) }
    var from by rememberSaveable(ref.account) { mutableStateOf("") }
    var to by rememberSaveable(ref.account) { mutableStateOf("") }
    var count by rememberSaveable(ref.account) { mutableStateOf(PAGE) }
    var datesOpen by rememberSaveable(ref.account) { mutableStateOf(false) }
    val today = remember { Clock.System.todayIn(TimeZoneContext.System.currentTimeZone()) }
    val chosenAsset = page.assets.firstOrNull { it.symbol == asset }
    val filter = PaymentFilter(chosenAsset?.key, typedDate(from, today), typedDate(to, today))
    val charted = chosenAsset ?: page.assets.singleOrNull()
    val payments = read(pages, ref, filter, count) { pages.payments(ref.account, filter, count) }
    val chart = read(pages, ref, charted?.key) { charted?.key?.let { pages.chart(ref.account, it) } }
    val about = read(pages, ref) { pages.about(ref.account) }
    var choice by rememberSaveable(ref.account) { mutableStateOf(OrderChoice.ALL) }
    val orders = read(pages, ref, choice) { pages.orders(ref.account, choice, PAGE) }
    val actions =
        listOfNotNull(
            PageAction("Rename") { show(Dialog.RENAME) },
            PageAction("Merge") { open(MergeRef(page.account)) },
            PageAction("Delete", !asking.busy) { asking.ask { pages.delete(listOf(page.account)) } }.takeIf { page.deletable },
            PageAction("Say what it is worth") { show(Dialog.WORTH) }.takeIf { page.ours && page.assets.isNotEmpty() },
        )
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
        verdict = page.verdict.map { verdictLine(pages, page, it, asking, show) },
    ) {
        if (page.uncounted > 0) {
            item("uncounted") { TextAction(PageAction("Open To do") { goTo(Place.TO_DO) }) }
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
                        Folded(
                            "Dates",
                            datesOpen,
                            { datesOpen = it },
                            says = listOf(from, to).filter { it.isNotEmpty() }.joinToString(" to "),
                        ) {
                            DateInput(from, { from = it }, today, label = "From", onClear = { from = "" })
                            DateInput(to, { to = it }, today, label = "To", onClear = { to = "" })
                        }
                    }
                }
                paymentLines(this@AccountDetail, payments.value) { count += PAGE }
            }

            Tab.ORDERS -> {
                orderList(this@AccountDetail, orders, choice) { choice = it }
            }

            Tab.ABOUT -> {
                aboutPart(this@AccountDetail, pages, about.value, asking) { show(Dialog.ADD_FACT) }
            }
        }
    }
}

private fun PaneScope.verdictLine(
    pages: AccountsPages,
    page: AccountPage,
    said: Said,
    asking: Asking,
    show: (Dialog) -> Unit,
): VerdictLine =
    VerdictLine(
        said.standing,
        said.says,
        actions =
            said.remedies.map { remedy ->
                when (remedy) {
                    is Remedy.Merge -> {
                        PageAction("Merge") { open(MergeRef(page.account, remedy.with)) }
                    }

                    is Remedy.NotSame -> {
                        PageAction("They are two", !asking.busy) {
                            asking.ask { pages.notSame(page.account, remedy.other) }
                        }
                    }

                    Remedy.SayWhose -> {
                        PageAction("Say whose") { show(Dialog.OWNER) }
                    }

                    is Remedy.SeeCheck -> {
                        PageAction("See where") { open(BalanceCheckRef(page.account, remedy.name, remedy.asset)) }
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

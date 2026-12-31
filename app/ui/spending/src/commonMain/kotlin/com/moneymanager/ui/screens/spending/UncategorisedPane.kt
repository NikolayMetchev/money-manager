package com.moneymanager.ui.screens.spending

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.moneymanager.domain.model.setup.CategoryNode
import com.moneymanager.importengineapi.CategoryChoice
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.core.TransactionRef
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.spending.Assignment
import com.moneymanager.presenter.spending.GroupOrder
import com.moneymanager.presenter.spending.PaymentGroup
import com.moneymanager.presenter.spending.PaymentLine
import com.moneymanager.presenter.spending.SpendingPages
import com.moneymanager.presenter.spending.UncategorisedGroupRef
import com.moneymanager.presenter.spending.UncategorisedModel
import com.moneymanager.presenter.transactions.TransactionPages
import com.moneymanager.ui.components.AmountText
import com.moneymanager.ui.components.Choices
import com.moneymanager.ui.components.Empty
import com.moneymanager.ui.components.Icon
import com.moneymanager.ui.components.LinkRow
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.Remark
import com.moneymanager.ui.components.Rule
import com.moneymanager.ui.components.Symbol
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.components.touchable
import com.moneymanager.ui.foundation.PageRead
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent

/** This many groups, and payments of a group, are drawn at once, and more when they are asked for. */
private const val GROUPS = 30
private const val PAYMENTS = 10
private const val MORE_PAYMENTS = 100

@Composable
internal fun PaneScope.UncategorisedPane(
    pages: SpendingPages,
    transactions: TransactionPages,
    state: SpendingState,
    startsAllTime: Boolean,
) {
    val started by readCached("spending.start", pages) { pages.start() }
    val period = state.period ?: (started as? PageRead.Ready)?.value
    var allTime by rememberSaveable { mutableStateOf(startsAllTime) }
    if (period == null) {
        ReadContent(started) {}
        return
    }
    val span = period.takeUnless { allTime }
    // With the period it was read for, as the figures of the period before stay up while another is read.
    val result by readCached("spending.uncategorisedWithSpan", pages, span, people) { span to pages.uncategorised(span, people) }
    val categories by readCached("spending.categories", pages) { pages.categories() }
    var wentOut by rememberSaveable { mutableStateOf(true) }
    var order by rememberSaveable { mutableStateOf(GroupOrder.MOST) }
    var shownGroups by rememberSaveable { mutableIntStateOf(GROUPS) }
    var unfolded by rememberSaveable { mutableStateOf(emptySet<String>()) }
    var shownPayments by rememberSaveable { mutableIntStateOf(PAYMENTS) }
    var unticked by rememberSaveable { mutableStateOf(emptySet<Long>()) }
    var reviewing by rememberSaveable { mutableStateOf(false) }
    var leftOut by rememberSaveable { mutableStateOf(emptySet<String>()) }
    val known = (categories as? PageRead.Ready)?.value.orEmpty()
    val purchases = purchaseFinder(transactions)
    val small = Theme.smallScreen

    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp), Arrangement.spacedBy(8.dp)) {
        PageHeading("No category", back = back)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Choices(listOf(true, false), wentOut, { wentOut = it }, { if (it) "Went out" else "Came in" })
            Choices(listOf(false, true), allTime, { allTime = it }, { if (it) "All time" else period.title })
        }
        SaveNotices(pages)
        purchases.Notices()
        ReadContent(result) { [readSpan, read] ->
            val model = read.model(wentOut, order)
            if (model.count == 0) {
                Empty(if (wentOut) "Everything that went out has a category" else "Everything that came in has a category")
                return@ReadContent
            }
            Summary(model)
            val suggested = model.suggested
            if (suggested.isNotEmpty()) {
                val payments = suggested.sumOf { it.count }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Words(
                        "${suggested.size} ${if (suggested.size == 1) "has a suggestion" else "have a suggestion"}, " +
                            "for $payments ${if (payments == 1) "payment" else "payments"}",
                        Modifier.weight(1f),
                        Theme.type.small,
                        Theme.colours.quiet,
                    )
                    if (!reviewing) {
                        TextAction(
                            PageAction("Accept all suggestions", writes = true) {
                                leftOut = emptySet()
                                reviewing = true
                            },
                        )
                    }
                }
            }
            if (reviewing) {
                Review(suggested, leftOut, onToggle = { leftOut = if (it in leftOut) leftOut - it else leftOut + it }, {
                    reviewing = false
                }) {
                    pages.give("the suggestions", suggested.filter { it.key !in leftOut }.map { it.accepted() })
                    reviewing = false
                }
                return@ReadContent
            }
            Choices(GroupOrder.entries, order, { order = it }, { it.label })
            // Another list starts at its top, not wherever the one it shares a name with had got to.
            val list = remember(readSpan, wentOut, order) { LazyListState() }
            LazyColumn(Modifier.fillMaxSize(), state = list) {
                for (group in model.groups.take(shownGroups)) {
                    // A small screen has a page for each group, and a wide one unfolds it where it is.
                    val open = !small && group.key in unfolded
                    item(group.key) {
                        GroupHeading(group, open, onToggle = {
                            if (small) {
                                open(UncategorisedGroupRef(group.key, wentOut, allTime))
                            } else {
                                unfolded = if (open) unfolded - group.key else unfolded + group.key
                                shownPayments = PAYMENTS
                            }
                        }) {
                            GroupAnswers(pages, group, known, unticked, purchases)
                        }
                    }
                    if (open) {
                        for (payment in group.payments.take(shownPayments)) {
                            item("${group.key} ${payment.transaction} ${payment.amount}") {
                                PaymentRow(group, payment, unticked, purchases, Modifier.padding(start = 24.dp)) {
                                    unticked = unticked.toggled(it)
                                }
                            }
                        }
                        item("${group.key} end") {
                            GroupEnd(pages, group, known, unticked, group.payments.size - shownPayments) {
                                shownPayments += MORE_PAYMENTS
                            }
                        }
                    }
                }
                if (model.groups.size > shownGroups) {
                    item("more") {
                        LinkRow("${model.groups.size - shownGroups} more who were paid", { shownGroups += GROUPS })
                    }
                }
            }
        }
    }
    purchases.Dialogs()
}

/** One group as a page, on a small screen. */
@Composable
internal fun PaneScope.UncategorisedGroupPane(
    pages: SpendingPages,
    transactions: TransactionPages,
    state: SpendingState,
    ref: UncategorisedGroupRef,
) {
    val started by readCached("spending.start", pages) { pages.start() }
    val period = state.period ?: (started as? PageRead.Ready)?.value
    if (period == null) {
        ReadContent(started) {}
        return
    }
    val span = period.takeUnless { ref.allTime }
    val result by readCached("spending.uncategorised", pages, span, people) { pages.uncategorised(span, people) }
    val categories by readCached("spending.categories", pages) { pages.categories() }
    var shownPayments by rememberSaveable { mutableIntStateOf(PAYMENTS) }
    var unticked by rememberSaveable { mutableStateOf(emptySet<Long>()) }
    val known = (categories as? PageRead.Ready)?.value.orEmpty()
    val purchases = purchaseFinder(transactions)

    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp), Arrangement.spacedBy(8.dp)) {
        ReadContent(result) { read ->
            val group = read.model(ref.wentOut, GroupOrder.MOST).groups.firstOrNull { it.key == ref.group }
            if (group == null) {
                PageHeading("No category", back = back)
                SaveNotices(pages)
                Empty("Nothing is left here")
                return@ReadContent
            }
            PageHeading(group.name, facts = listOf(countOf(group.count), if (ref.wentOut) "Went out" else "Came in"), back = back)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                for (total in group.totals) AmountText(total, color = Theme.colours.ink, whole = true)
            }
            SaveNotices(pages)
            purchases.Notices()
            // With all of them given, there is nothing to stay for, and the list says what was saved.
            GroupAnswers(pages, group, known, unticked, purchases) { given -> if (given == group.count) close() }
            LazyColumn(Modifier.fillMaxSize()) {
                for (payment in group.payments.take(shownPayments)) {
                    item("${payment.transaction} ${payment.amount}") {
                        PaymentRow(group, payment, unticked, purchases) { unticked = unticked.toggled(it) }
                    }
                }
                item("end") {
                    GroupEnd(pages, group, known, unticked, group.payments.size - shownPayments) {
                        shownPayments += MORE_PAYMENTS
                    }
                }
            }
        }
    }
    purchases.Dialogs()
}

private fun Set<Long>.toggled(record: Long) = if (record in this) this - record else this + record

private fun countOf(payments: Int) = if (payments == 1) "1 payment" else "$payments payments"

private fun PaymentGroup.records(unticked: Set<Long> = emptySet()) = payments.map { it.record }.filter { it !in unticked }

private fun PaymentGroup.accepted() = Assignment(records(), CategoryChoice.Existing(checkNotNull(suggestion).id))

@Composable
private fun Summary(model: UncategorisedModel) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Words(countOf(model.count))
        for (total in model.totals) AmountText(total, color = Theme.colours.ink, whole = true)
    }
}

/** The suggestions, each with its count, so that any can be taken out before they are all given. */
@Composable
private fun Review(
    suggested: List<PaymentGroup>,
    leftOut: Set<String>,
    onToggle: (String) -> Unit,
    onCancel: () -> Unit,
    onSave: () -> Unit,
) {
    LazyColumn(Modifier.fillMaxWidth()) {
        item("actions") {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                TextAction(PageAction("Give these categories", suggested.any { it.key !in leftOut }, run = onSave, writes = true))
                TextAction(PageAction("Cancel", run = onCancel))
            }
        }
        for (group in suggested) {
            item(group.key) {
                ListRow(
                    "${group.name}: ${group.suggestion?.name}",
                    about = listOfNotNull(countOf(group.count), group.accordingTo?.let { "according to $it" }).joinToString(", "),
                    amounts = group.totals,
                    ticked = group.key !in leftOut,
                    onClick = { onToggle(group.key) },
                )
                Rule()
            }
        }
    }
}

@Composable
private fun GroupHeading(
    group: PaymentGroup,
    open: Boolean,
    onToggle: () -> Unit,
    answers: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClickLabel = if (open) "Close" else "Open", onClick = onToggle),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Symbol(if (open) Icon.DOWN else Icon.RIGHT, Theme.colours.quiet, Modifier.padding(top = 12.dp), 12.dp)
            ListRow(group.name, Modifier.weight(1f), about = countOf(group.count), amounts = group.totals)
        }
        Column(Modifier.padding(start = 24.dp, bottom = 6.dp)) { answers() }
        Rule()
    }
}

/** What a group can be given, with what is suggested and what a bank calls it. */
@Composable
private fun PaneScope.GroupAnswers(
    pages: SpendingPages,
    group: PaymentGroup,
    categories: List<CategoryNode>,
    unticked: Set<Long>,
    purchases: PurchaseFinder,
    onGiven: (Int) -> Unit = {},
) {
    fun give(choice: CategoryChoice) {
        val records = group.records(unticked)
        pages.give(group.name, listOf(Assignment(records, choice)))
        onGiven(records.size)
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        if (group.unidentified) {
            Remark("Nobody has said where this went")
            TextAction(PageAction("To do") { goTo(Place.TO_DO) })
            return@FlowRow
        }
        group.suggestion?.let { suggestion ->
            val according = group.accordingTo?.let { ", according to $it" }.orEmpty()
            Words("Suggested: ${suggestion.name}$according", style = Theme.type.small)
            TextAction(PageAction("Accept", writes = true) { give(CategoryChoice.Existing(suggestion.id)) })
        }
        group.bankSays?.let { Words(it, style = Theme.type.small, color = Theme.colours.quiet) }
        CategoryPicker("Choose", categories, ::give)
        group.payments
            .singleOrNull()
            ?.takeIf { it.findsPurchase }
            ?.let { purchases.Action(it.transaction) }
    }
}

/** A payment of an unfolded group: ticking it leaves it out of what the group is given. */
@Composable
private fun PaneScope.PaymentRow(
    group: PaymentGroup,
    payment: PaymentLine,
    unticked: Set<Long>,
    purchases: PurchaseFinder,
    modifier: Modifier = Modifier,
    onTick: (Long) -> Unit,
) {
    // A date in its own column leaves a narrow screen no room for the rest.
    val small = Theme.smallScreen
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ListRow(
                payment.description,
                Modifier.weight(1f),
                about = if (small) payment.date else "",
                date = if (small) "" else payment.date,
                amounts = listOf(payment.amount),
                ticked = if (group.unidentified) null else payment.record !in unticked,
                chosen = chosen == TransactionRef(payment.transaction),
                onClick = {
                    if (group.unidentified) open(TransactionRef(payment.transaction)) else onTick(payment.record)
                },
            )
            Column(
                Modifier
                    .clickable(role = Role.Button) { open(TransactionRef(payment.transaction)) }
                    .semantics { contentDescription = "Open ${payment.description} of ${payment.date}" }
                    .touchable(34.dp)
                    .padding(horizontal = 8.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Symbol(Icon.RIGHT, Theme.colours.quiet, size = 14.dp)
            }
        }
        if (payment.findsPurchase) purchases.Action(payment.transaction)
        Rule()
    }
}

@Composable
private fun GroupEnd(
    pages: SpendingPages,
    group: PaymentGroup,
    categories: List<CategoryNode>,
    unticked: Set<Long>,
    more: Int,
    onMore: () -> Unit,
) {
    Column(Modifier.padding(start = 24.dp, bottom = 8.dp)) {
        if (more > 0) TextAction(PageAction("$more more", run = onMore))
        if (group.unidentified) return@Column
        val records = group.records(unticked)
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Words("${records.size} of ${group.count} chosen", style = Theme.type.small, color = Theme.colours.quiet)
            if (records.isNotEmpty()) {
                CategoryPicker("Give these a category", categories, { choice ->
                    pages.give(group.name, listOf(Assignment(records, choice)))
                })
            }
        }
    }
}

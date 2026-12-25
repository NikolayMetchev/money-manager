package com.moneymanager.screens.spending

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
import com.moneymanager.core.engine.CategoryChoice
import com.moneymanager.core.queries.CategoryNode
import com.moneymanager.pages.frame.Place
import com.moneymanager.pages.frame.TransactionRef
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.spending.Assignment
import com.moneymanager.pages.spending.GroupOrder
import com.moneymanager.pages.spending.PaymentGroup
import com.moneymanager.pages.spending.SpendingPages
import com.moneymanager.pages.spending.UncategorisedModel
import com.moneymanager.screens.frame.PageRead
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.frame.ReadContent
import com.moneymanager.screens.parts.AmountText
import com.moneymanager.screens.parts.Choices
import com.moneymanager.screens.parts.Empty
import com.moneymanager.screens.parts.Icon
import com.moneymanager.screens.parts.LinkRow
import com.moneymanager.screens.parts.ListRow
import com.moneymanager.screens.parts.PageHeading
import com.moneymanager.screens.parts.Remark
import com.moneymanager.screens.parts.Rule
import com.moneymanager.screens.parts.Symbol
import com.moneymanager.screens.parts.TextAction
import com.moneymanager.screens.parts.Theme
import com.moneymanager.screens.parts.Words
import com.moneymanager.screens.parts.touchable

/** This many groups, and payments of a group, are drawn at once, and more when they are asked for. */
private const val GROUPS = 30
private const val PAYMENTS = 10
private const val MORE_PAYMENTS = 100

@Composable
internal fun PaneScope.UncategorisedPane(
    pages: SpendingPages,
    state: SpendingState,
    startsAllTime: Boolean,
) {
    val started by read(pages) { pages.start() }
    val period = state.period ?: (started as? PageRead.Ready)?.value
    var allTime by rememberSaveable { mutableStateOf(startsAllTime) }
    if (period == null) {
        ReadContent(started) {}
        return
    }
    val span = period.takeUnless { allTime }
    // With the period it was read for, as the figures of the period before stay up while another is read.
    val result by read(pages, span, people) { span to pages.uncategorised(span, people) }
    val categories by read(pages) { pages.categories() }
    var wentOut by rememberSaveable { mutableStateOf(true) }
    var order by rememberSaveable { mutableStateOf(GroupOrder.MOST) }
    var shownGroups by rememberSaveable { mutableIntStateOf(GROUPS) }
    var unfolded by rememberSaveable { mutableStateOf(emptySet<String>()) }
    var shownPayments by rememberSaveable { mutableIntStateOf(PAYMENTS) }
    var unticked by rememberSaveable { mutableStateOf(emptySet<Long>()) }
    var reviewing by rememberSaveable { mutableStateOf(false) }
    var leftOut by rememberSaveable { mutableStateOf(emptySet<String>()) }
    val known = (categories as? PageRead.Ready)?.value.orEmpty()

    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp), Arrangement.spacedBy(8.dp)) {
        PageHeading("No category", back = back)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Choices(listOf(true, false), wentOut, { wentOut = it }, { if (it) "Went out" else "Came in" })
            Choices(listOf(false, true), allTime, { allTime = it }, { if (it) "All time" else period.title })
        }
        SaveNotices(pages)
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
                    val open = group.key in unfolded
                    item(group.key) {
                        GroupHeading(pages, group, known, open, unticked) {
                            unfolded = if (open) unfolded - group.key else unfolded + group.key
                            shownPayments = PAYMENTS
                        }
                    }
                    if (open) {
                        for (payment in group.payments.take(shownPayments)) {
                            item("${group.key} ${payment.transaction} ${payment.amount}") {
                                Row(Modifier.padding(start = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                                    ListRow(
                                        payment.description,
                                        Modifier.weight(1f),
                                        date = payment.date,
                                        amounts = listOf(payment.amount),
                                        ticked = if (group.unidentified) null else payment.record !in unticked,
                                        chosen = chosen == TransactionRef(payment.transaction),
                                        onClick = {
                                            if (group.unidentified) {
                                                open(TransactionRef(payment.transaction))
                                            } else {
                                                unticked =
                                                    if (payment.record in unticked) {
                                                        unticked - payment.record
                                                    } else {
                                                        unticked + payment.record
                                                    }
                                            }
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
                                Rule()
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
}

private fun PaymentGroup.records(unticked: Set<Long> = emptySet()) = payments.map { it.record }.filter { it !in unticked }

private fun PaymentGroup.accepted() = Assignment(records(), CategoryChoice.Existing(checkNotNull(suggestion).id))

@Composable
private fun Summary(model: UncategorisedModel) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Words("${model.count} ${if (model.count == 1) "payment" else "payments"}")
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
                    about = "${group.count} ${if (group.count == 1) "payment" else "payments"}",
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
private fun PaneScope.GroupHeading(
    pages: SpendingPages,
    group: PaymentGroup,
    categories: List<CategoryNode>,
    open: Boolean,
    unticked: Set<Long>,
    onToggle: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClickLabel = if (open) "Close" else "Open", onClick = onToggle),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Symbol(if (open) Icon.DOWN else Icon.RIGHT, Theme.colours.quiet, Modifier.padding(top = 12.dp), 12.dp)
            ListRow(
                group.name,
                Modifier.weight(1f),
                about = "${group.count} ${if (group.count == 1) "payment" else "payments"}",
                amounts = group.totals,
            )
        }
        FlowRow(
            Modifier.padding(start = 24.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (group.unidentified) {
                Remark("Nobody has said where this went")
                TextAction(PageAction("To do") { goTo(Place.TO_DO) })
            } else {
                group.suggestion?.let { suggestion ->
                    Words("Suggested: ${suggestion.name}", style = Theme.type.small)
                    TextAction(
                        PageAction("Accept", writes = true) {
                            pages.give(group.name, listOf(Assignment(group.records(unticked), CategoryChoice.Existing(suggestion.id))))
                        },
                    )
                }
                CategoryPicker("Choose", categories, { choice ->
                    pages.give(group.name, listOf(Assignment(group.records(unticked), choice)))
                })
            }
        }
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

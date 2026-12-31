package com.moneymanager.ui.screens.reconciliation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.checks.ChecksPages
import com.moneymanager.presenter.checks.EventPage
import com.moneymanager.presenter.checks.NEAR_DAYS
import com.moneymanager.presenter.checks.NearLine
import com.moneymanager.presenter.checks.missingFee
import com.moneymanager.presenter.checks.selectionSays
import com.moneymanager.presenter.core.ComparedEventRef
import com.moneymanager.presenter.core.TransactionRef
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.transactions.AddPaymentRef
import com.moneymanager.ui.components.Asking
import com.moneymanager.ui.components.DetailPage
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.PickerButton
import com.moneymanager.ui.components.PickerRow
import com.moneymanager.ui.components.PickerRows
import com.moneymanager.ui.components.PrimaryButton
import com.moneymanager.ui.components.Remark
import com.moneymanager.ui.components.Section
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.components.rememberAsking
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent

private const val WIDER_DAYS = 14

/** One event of theirs, with what we have around it, so that it can be answered where it is. */
@Composable
internal fun PaneScope.EventPane(
    pages: ChecksPages,
    ref: ComparedEventRef,
) {
    var days by rememberSaveable(ref.toString()) { mutableStateOf(NEAR_DAYS) }
    var allAssets by rememberSaveable(ref.toString()) { mutableStateOf(false) }
    val result by readCached("checks.event", pages, ref, people, days, allAssets) {
        pages.event(ref.comparison, ref.record, people, days, allAssets)
    }
    val asking = rememberAsking(ref)
    ReadContent(result) { page ->
        if (page == null) {
            DetailPage("This event is gone", back = back)
        } else {
            Event(pages, page, asking, days, allAssets, { days = it }, { allAssets = it })
        }
    }
}

@Composable
private fun PaneScope.Event(
    pages: ChecksPages,
    page: EventPage,
    asking: Asking,
    days: Int,
    allAssets: Boolean,
    onDays: (Int) -> Unit,
    onAssets: (Boolean) -> Unit,
) {
    var ticked by rememberSaveable(page.comparison, page.record) { mutableStateOf(emptyList<Long>()) }
    var accounts by rememberSaveable(page.comparison, page.record) { mutableStateOf(emptyMap<Long, Long>()) }
    // What was near before a fee was added, so that the fee is chosen with the others once it is saved.
    var before by rememberSaveable(page.comparison, page.record) { mutableStateOf(emptyList<Long>()) }
    LaunchedEffect(page.near) {
        if (before.isEmpty()) return@LaunchedEffect
        val added = page.near.map { it.transaction }.distinct() - before.toSet()
        if (added.isNotEmpty()) {
            ticked = ticked + added
            before = emptyList()
        }
    }
    DetailPage(page.title, back = back, facts = listOf(page.says)) {
        items(page.lines.size, { "line $it" }) { index ->
            val line = page.lines[index]
            ListRow(
                line.title,
                about = line.about,
                amounts = line.amounts,
                chosen = chosen == line.ref,
                onClick = line.ref?.let { { open(it) } },
            )
        }
        page.uncovered?.let { says -> item("uncovered") { Remark(says, Modifier.padding(top = 8.dp)) } }
        saidItems(pages, page, asking)
        if (page.missing.isNotEmpty() || page.near.isNotEmpty()) {
            nearItems(this@Event, page, days, allAssets, ticked, { ticked = it }, onDays, onAssets)
        }
        if (page.ignorable || page.countable) {
            item("actions") {
                val selected = page.near.filter { it.transaction in ticked }
                Words(selectionSays(page, selected), Modifier.padding(vertical = 6.dp))
                missingFee(page, selected)?.let { form ->
                    TextAction(
                        PageAction("Add the fee", writes = true) {
                            before = page.near.map { it.transaction }.distinct()
                            open(AddPaymentRef(form))
                        },
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PrimaryButton(
                        PageAction("These are the same", selected.isNotEmpty() && !asking.busy, writes = true) {
                            asking.ask(onSaved = { ticked = emptyList() }) {
                                pages.sameEvent(listOf(page.record), selected.map { it.transaction }.distinct(), true)
                            }
                        },
                    )
                    if (page.countable) {
                        TextAction(
                            PageAction("Count it", !asking.busy && page.unlinked.all { it.line in accounts }, writes = true) {
                                asking.ask { pages.count(listOf(page.record), accounts) }
                            },
                        )
                    }
                    if (page.ignorable) {
                        TextAction(
                            PageAction("Ignore it", !asking.busy, writes = true) { asking.ask { pages.ignore(listOf(page.record)) } },
                        )
                    }
                }
                if (page.partly) {
                    Remark("A part agrees already, so counting it would not add what is missing")
                }
            }
        }
        if (page.countable) {
            items(page.unlinked.size, { "unlinked ${page.unlinked[it].line}" }) { index ->
                val line = page.unlinked[index]
                val chosen = page.accounts.firstOrNull { it.id == accounts[line.line] }?.name
                Words("Where did the other side go? ${line.words}")
                PickerButton(
                    chosen ?: "Choose an account",
                    { query ->
                        PickerRows(
                            page.accounts
                                .filter { it.name.contains(query.trim(), ignoreCase = true) }
                                .map { pick -> PickerRow(pick.name) { accounts = accounts + (line.line to pick.id) } },
                        )
                    },
                )
            }
        }
    }
}

private fun LazyListScope.saidItems(
    pages: ChecksPages,
    page: EventPage,
    asking: Asking,
) {
    items(page.said.size, { "said $it" }) { index ->
        val said = page.said[index]
        Words(said.words, Modifier.padding(top = 8.dp))
        TextAction(PageAction("Undo", !asking.busy, writes = true) { asking.ask { pages.undo(said.decisions) } })
    }
}

private fun LazyListScope.nearItems(
    scope: PaneScope,
    page: EventPage,
    days: Int,
    allAssets: Boolean,
    ticked: List<Long>,
    onTick: (List<Long>) -> Unit,
    onDays: (Int) -> Unit,
    onAssets: (Boolean) -> Unit,
) {
    item("near title") {
        val window = if (days == 1) "1 day" else "$days days"
        Section("Ours, up to $window from it", Modifier.padding(top = 14.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                TextAction(
                    PageAction(if (days == NEAR_DAYS) "Up to $WIDER_DAYS days" else "Up to $NEAR_DAYS days") {
                        onDays(if (days == NEAR_DAYS) WIDER_DAYS else NEAR_DAYS)
                    },
                )
                TextAction(PageAction(if (allAssets) "Only its assets" else "Every asset") { onAssets(!allAssets) })
            }
            if (page.near.isEmpty()) Remark("Nothing of ours is near it", Modifier.padding(vertical = 6.dp))
        }
    }
    items(page.near.size, { "near ${page.near[it].leg}" }) { index ->
        scope.Near(page.near[index], ticked, onTick)
    }
}

@Composable
private fun PaneScope.Near(
    line: NearLine,
    ticked: List<Long>,
    onTick: (List<Long>) -> Unit,
) {
    ListRow(
        line.description,
        date = line.date,
        about = listOfNotNull(line.account, line.partner).joinToString("  ·  "),
        amounts = listOf(line.amount),
        ticked = line.transaction in ticked,
        onClick = {
            if (!line.locked) {
                onTick(if (line.transaction in ticked) ticked - line.transaction else ticked + line.transaction)
            }
        },
    )
    NearLinks(line)
}

@Composable
private fun PaneScope.NearLinks(line: NearLine) {
    TextAction(PageAction("See it") { open(TransactionRef(line.transaction, line.leg)) })
    if (line.locked) Remark("A person paired it, which has to be undone first")
}

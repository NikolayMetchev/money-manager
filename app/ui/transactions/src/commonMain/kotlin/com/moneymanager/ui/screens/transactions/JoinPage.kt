package com.moneymanager.ui.screens.transactions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.core.TransactionRef
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.transactions.Difference
import com.moneymanager.presenter.transactions.JoinChoice
import com.moneymanager.presenter.transactions.JoinComparison
import com.moneymanager.presenter.transactions.JoinSide
import com.moneymanager.presenter.transactions.TransactionPages
import com.moneymanager.query.TransactionFilter
import com.moneymanager.ui.components.Asking
import com.moneymanager.ui.components.Choices
import com.moneymanager.ui.components.DetailPage
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.PrimaryButton
import com.moneymanager.ui.components.TableColumn
import com.moneymanager.ui.components.TableHeading
import com.moneymanager.ui.components.TableRow
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.components.WorkingOut
import com.moneymanager.ui.components.rememberAsking
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent
import kotlinx.coroutines.launch

/** The shares of the width that the columns of the comparison take. */
private const val NAMES = 1.2f
private const val SIDE = 1.3f
private const val APART = 0.7f

/**
 * Joining one payment with another: what is likely, or any from the list, and then the two side by side. It is one page,
 * so that cancelling leaves all of it at once.
 */
@Composable
internal fun PaneScope.JoinPage(
    pages: TransactionPages,
    transaction: Long,
) {
    var other by rememberSaveable(transaction) { mutableStateOf<Long?>(null) }
    var searching by rememberSaveable(transaction) { mutableStateOf(false) }
    var filter by remember(transaction) { mutableStateOf(TransactionFilter()) }
    val asking = rememberAsking(transaction)
    val scope = rememberCoroutineScope()
    val cancel = PageAction("Cancel") { close() }
    val chosen = other
    when {
        chosen != null -> {
            Compared(pages, asking, transaction, chosen, cancel, onOther = { other = null }) { record ->
                scope.launch {
                    val kept = pages.joining.transactionOf(record)
                    if (kept == null || kept == transaction) close() else replaceOpener(TransactionRef(kept))
                }
            }
        }

        searching -> {
            TransactionsList(
                pages,
                filter,
                onFilter = { filter = it },
                choosing =
                    Choosing("Join with which?", transaction, PageAction("Back to the likely ones") { searching = false }) {
                        searching = false
                        other = it
                    },
            )
        }

        else -> {
            Likely(pages, transaction, cancel, onSearch = { searching = true }) { other = it }
        }
    }
}

@Composable
private fun PaneScope.Likely(
    pages: TransactionPages,
    transaction: Long,
    cancel: PageAction,
    onSearch: () -> Unit,
    onChoose: (Long) -> Unit,
) {
    val result by readCached("transactions.joining.choices", pages, transaction) { pages.joining.choices(transaction) }
    ReadContent(result) { choices ->
        DetailPage("Join with another payment", actions = listOf(cancel), back = back) {
            item { Words(if (choices.isEmpty()) "No payment near this one is like it" else "Likely", style = Theme.type.heading) }
            items(choices.size) { Choice(choices[it], onChoose) }
            item {
                Row(Modifier.padding(top = 12.dp)) {
                    TextAction(PageAction("Not there? Search all transactions…", run = onSearch))
                }
            }
        }
    }
}

@Composable
private fun Choice(
    choice: JoinChoice,
    onChoose: (Long) -> Unit,
) {
    val side = choice.side
    ListRow(
        listOf(side.account, side.description).filter { it.isNotBlank() }.joinToString(", "),
        about = "${side.date} · ${choice.note}",
        amounts = listOf(side.amount),
        onClick = { onChoose(side.transaction) },
    )
}

/** One line of the comparison: what each says, and by how much they differ. */
private data class Fact(
    val name: String,
    val first: String,
    val second: String,
    val apart: String = "",
) {
    val differs: Boolean get() = first != second
}

private fun facts(comparison: JoinComparison): List<Fact> {
    fun fact(
        name: String,
        apart: String = "",
        say: (JoinSide) -> String,
    ) = Fact(name, say(comparison.first), say(comparison.second), apart)
    return listOf(
        fact("Date", comparison.datesApart) { it.date },
        fact("Amount", comparison.amountsApart) { it.amount.toString() },
        fact("Account") { it.account },
        fact("Other side") { it.otherSide },
        fact("Description") { it.description },
    )
}

@Composable
private fun PaneScope.Compared(
    pages: TransactionPages,
    asking: Asking,
    first: Long,
    second: Long,
    cancel: PageAction,
    onOther: () -> Unit,
    onJoined: (record: Long) -> Unit,
) {
    val result by readCached("transactions.joinPreview", pages, first, second) {
        val record = pages.joining.recordOf(first)
        pages.joining.compare(first, second) to record
    }
    var answer by remember(first, second) { mutableStateOf<Difference?>(null) }
    var everything by rememberSaveable(first, second) { mutableStateOf(false) }
    // A small screen shows what differs, and the rest when asked.
    val small = Theme.smallScreen
    ReadContent(result) { [comparison, record] ->
        DetailPage("Are these one payment?", back = back) {
            if (comparison == null || record == null) {
                item { Words("This payment is gone") }
                item { TextAction(cancel) }
                return@DetailPage
            }
            comparisonTable(comparison, small, everything) { everything = true }
            item { Others(comparison.first) }
            item { Others(comparison.second) }
            item { Answers(comparison, answer) { answer = it } }
            item {
                Column(Modifier.padding(top = 14.dp), Arrangement.spacedBy(10.dp)) {
                    if (asking.busy) WorkingOut()
                    FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
                        TextAction(cancel)
                        TextAction(PageAction("Choose another", run = onOther))
                        PrimaryButton(
                            PageAction("They are one", enabled = comparison.ready(answer) && !asking.busy, writes = true) {
                                asking.ask(onSaved = { onJoined(record) }) { pages.joining.ask(first, second, answer) }
                            },
                        )
                    }
                }
            }
        }
    }
}

/**
 * Two payments side by side, with what differs marked. A small screen shows what differs, and the rest once [onEverything]
 * was asked for. "Are these one?" of To do shows it too.
 */
fun LazyListScope.comparisonTable(
    comparison: JoinComparison,
    small: Boolean,
    everything: Boolean,
    onEverything: () -> Unit,
) {
    val all = facts(comparison)
    val shown = if (small && !everything) all.filter { it.differs } else all
    item("compared heading") { TableHeading(columns(comparison)) }
    items(shown.size) { TableRow(columns(comparison), shown[it]) }
    if (small && shown.size < all.size) {
        item("compared rest") { TextAction(PageAction("Show what agrees", run = onEverything)) }
    }
}

private fun columns(comparison: JoinComparison): List<TableColumn<Fact>> {
    @Composable
    fun value(
        text: String,
        differs: Boolean,
    ) = Words(text, style = if (differs) Theme.type.name else Theme.type.body)
    return listOf(
        TableColumn("", NAMES) { Words(it.name, color = Theme.colours.quiet) },
        TableColumn(comparison.first.source, SIDE) { value(it.first, it.differs) },
        TableColumn(comparison.second.source, SIDE) { value(it.second, it.differs) },
        TableColumn("", APART, atEnd = true) { Words(it.apart, style = Theme.type.small, color = Theme.colours.quiet) },
    )
}

/** The other records of one side, which say the same payment. */
@Composable
private fun Others(side: JoinSide) {
    if (side.more.isEmpty()) return
    Words("${side.source} is also said by ${side.more.joinToString("; ")}", style = Theme.type.small, color = Theme.colours.quiet)
}

@Composable
private fun Answers(
    comparison: JoinComparison,
    chosen: Difference?,
    onChoose: (Difference) -> Unit,
) {
    Column(Modifier.padding(top = 14.dp), Arrangement.spacedBy(6.dp)) {
        comparison.cannot?.let { Words(it, color = Theme.colours.wrong) }
        comparison.question?.let { Words(it, style = Theme.type.name) }
        Choices(comparison.answers, chosen, onChoose, { it.words }, upright = true)
        comparison.remarks.forEach { Words(it, style = Theme.type.small, color = Theme.colours.quiet) }
    }
}

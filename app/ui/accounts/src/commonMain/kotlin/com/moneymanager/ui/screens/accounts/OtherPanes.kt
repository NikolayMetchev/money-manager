package com.moneymanager.ui.screens.accounts

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.accounts.AccountRef
import com.moneymanager.presenter.accounts.AccountsPages
import com.moneymanager.presenter.accounts.Choice
import com.moneymanager.presenter.accounts.MergeRef
import com.moneymanager.presenter.accounts.OrderRef
import com.moneymanager.presenter.accounts.PaymentWindow
import com.moneymanager.presenter.accounts.Unexplained
import com.moneymanager.presenter.accounts.UnidentifiedRef
import com.moneymanager.presenter.accounts.unexplained
import com.moneymanager.presenter.core.TransactionRef
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.query.UNIDENTIFIED_ACCOUNT
import com.moneymanager.ui.components.Choices
import com.moneymanager.ui.components.DetailPage
import com.moneymanager.ui.components.Empty
import com.moneymanager.ui.components.Form
import com.moneymanager.ui.components.LinkRow
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.PageColumn
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.Remark
import com.moneymanager.ui.components.Section
import com.moneymanager.ui.components.TextInput
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.components.rememberAsking
import com.moneymanager.ui.foundation.LocalBackgroundAsking
import com.moneymanager.ui.foundation.PageRead
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent
import kotlinx.coroutines.launch

private const val PAGE = 200

@Composable
internal fun PaneScope.UnidentifiedPane(
    pages: AccountsPages,
    ref: UnidentifiedRef,
) {
    var older by rememberSaveable(ref.name) { mutableStateOf(0) }
    val window = PaymentWindow(older)
    val result by readCached("accounts.unidentified", pages, ref, window) { pages.unidentified(ref.name, window) }
    // Only what is on no account at all is something to explain. A name that no account has yet is not.
    val missing by readCached("accounts.unexplained", pages, ref) {
        ref.name.takeIf { it == UNIDENTIFIED_ACCOUNT }?.let { pages.unexplained(it) }
    }
    val scrolling = rememberLazyListState()
    OlderAsScrolled(scrolling, (result as? PageRead.Ready)?.value) { older++ }
    ReadContent(result) { payments ->
        val unexplained = (missing as? PageRead.Ready)?.value
        val facts = unexplained?.let { "${it.payments} payments to explain" } ?: "Not identified"
        DetailPage(ref.name, facts = listOf(facts), back = back, state = scrolling) {
            if (unexplained != null) unexplainedPart(this@UnidentifiedPane, unexplained)
            paymentLines(this@UnidentifiedPane, PageRead.Ready(payments), ReadMore({ older++ }, {}))
        }
    }
}

private fun LazyListScope.unexplainedPart(
    scope: PaneScope,
    unexplained: Unexplained,
) {
    item("unexplained") {
        Column(Modifier.padding(bottom = 10.dp)) {
            if (unexplained.came.isNotEmpty()) {
                ListRow("Money that came, from nobody knows where", amounts = unexplained.came)
            }
            if (unexplained.went.isNotEmpty()) ListRow("Money that went, nobody knows where", amounts = unexplained.went)
            for (group in unexplained.groups) {
                val count = if (group.payments == 1) "1 payment" else "${group.payments} payments"
                val question = group.question
                if (question == null) {
                    ListRow(group.title, about = count)
                } else {
                    LinkRow(group.title, onClick = { scope.open(question) }, says = count)
                }
            }
        }
    }
}

@Composable
internal fun PaneScope.OrderPane(
    pages: AccountsPages,
    ref: OrderRef,
) {
    val result by readCached("accounts.order", pages, ref) { pages.order(ref.order) }
    ReadContent(result) { order ->
        if (order == null) {
            DetailPage("This order is gone", back = back)
        } else {
            val answer: (@Composable ColumnScope.() -> Unit)? =
                order.filled.takeIf { it.isNotEmpty() }?.let { lines -> { lines.forEach { Words(it) } } }
            DetailPage(order.title, facts = order.facts, back = back, answer = answer) {
                if (order.onlyTrades) item("only trades") { Remark("Only its trades are known") }
                item("trades") { Section("Trades") {} }
                if (order.trades.isEmpty()) item("no trades") { Empty("No trades") }
                items(order.trades.size) { index ->
                    val trade = order.trades[index]
                    ListRow(
                        trade.date,
                        amounts = trade.amounts,
                        note = trade.fee,
                        chosen = chosen == TransactionRef(trade.transaction),
                        onClick = { open(TransactionRef(trade.transaction)) },
                    )
                }
                if (order.history.isNotEmpty()) {
                    item("history") { Section("According to the exchange") { order.history.forEach { Remark(it) } } }
                }
            }
        }
    }
}

@Composable
internal fun PaneScope.MergePane(
    pages: AccountsPages,
    ref: MergeRef,
) {
    var other by rememberSaveable(ref.account) { mutableStateOf(ref.with) }
    val with = other
    if (with == null) {
        ChooseOther(pages, ref) { other = it }
        return
    }
    val result by readCached("accounts.merging", pages, ref, with) { pages.merging(ref.account, with) }
    val asking = rememberAsking(ref)
    // Merging takes long enough that nobody should have to stay on the page for it.
    val background = LocalBackgroundAsking.current ?: asking
    var mergedInto by remember(ref) { mutableStateOf<Long?>(null) }
    // Nothing is saved until it is applied in To do, so the page looks unchanged: without this it invites a second go.
    var asked by rememberSaveable(ref.account, with) { mutableStateOf(false) }
    // The account that this was opened from is part of the other now, or has a new name. Done here rather than
    // on saving, so that a person who has left this page stays where they are.
    LaunchedEffect(mergedInto) { mergedInto?.let { replaceOpener(AccountRef(it)) } }
    ReadContent(result) { merging ->
        if (merging == null) {
            DetailPage("This account is gone", back = back)
        } else {
            var shown by remember(merging) { mutableStateOf(merging.survivor.name) }
            PageColumn {
                PageHeading("Merge", facts = listOf("These two become one account"), back = back)
                ListRow(merging.survivor.name, about = listOf(merging.survivor.told, "stays").joinedWords())
                ListRow(merging.other.name, about = listOf(merging.other.told, "goes into it").joinedWords())
                val names = listOf(merging.survivor.name, merging.other.name).distinct()
                if (names.size > 1) {
                    Words("Which name is shown?")
                    Choices(names, shown, { shown = it }, { it }, upright = true)
                }
                if (asked) {
                    Remark("The merge is being prepared. Apply it in To do.")
                } else {
                    Form(
                        PageAction("Merge", !background.busy, writes = true) {
                            asked = true
                            val title = "Merge ${merging.other.name} into ${merging.survivor.name}"
                            val name = shown
                            background.ask(onSaved = { mergedInto = merging.survivor.id }, title = title) {
                                pages.merge(merging.survivor, merging.other, name)
                            }
                        },
                        onCancel = ::close,
                    ) {}
                }
            }
        }
    }
}

private fun List<String>.joinedWords(): String = filter { it.isNotEmpty() }.joinToString("  ·  ")

@Composable
private fun PaneScope.ChooseOther(
    pages: AccountsPages,
    ref: MergeRef,
    onChosen: (Long) -> Unit,
) {
    var find by rememberSaveable { mutableStateOf("") }
    val result by readCached("accounts.others", pages, ref) { pages.others(ref.account) }
    ReadContent(result) { others ->
        val shown = others.filter { it.name.contains(find.trim(), ignoreCase = true) }.take(PAGE)
        DetailPage("Merge", facts = listOf("Which is the same account?"), back = back) {
            item("find") { TextInput(find, { find = it }, "Find an account") }
            items(shown.size, { shown[it].id }) { index ->
                val choice: Choice = shown[index]
                ListRow(choice.name, about = choice.told, onClick = { onChosen(choice.id) })
            }
        }
    }
}

@Composable
internal fun PaneScope.AddAccountPane(pages: AccountsPages) {
    val result by readCached("accounts.choices", pages) { pages.choices() }
    val asking = rememberAsking("add account")
    val scope = rememberCoroutineScope()
    var name by rememberSaveable { mutableStateOf("") }
    var owner by remember { mutableStateOf<Choice?>(null) }
    var newOwner by rememberSaveable { mutableStateOf("") }
    ReadContent(result) { choices ->
        PageColumn {
            PageHeading("Add an account", back = back)
            Form(
                PageAction("Add", name.isNotBlank() && !asking.busy, writes = true) {
                    val added = name
                    asking.ask(onSaved = { scope.launch { pages.named(added)?.let { open(AccountRef(it)) } } }) {
                        pages.add(added, owner?.id, newOwner)
                    }
                },
                onCancel = { close() },
            ) {
                TextInput(name, { name = it }, "Name")
                ChoicePicker("Whose is it?", choices.people, owner, { owner = it }, none = "Nobody yet, or somebody new")
                if (owner == null) TextInput(newOwner, { newOwner = it }, "Name of a new person")
            }
        }
    }
}

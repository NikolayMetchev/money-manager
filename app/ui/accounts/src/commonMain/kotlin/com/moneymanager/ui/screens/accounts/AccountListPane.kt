package com.moneymanager.ui.screens.accounts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.moneymanager.domain.model.accounts.AssetKey
import com.moneymanager.presenter.accounts.AccountItem
import com.moneymanager.presenter.accounts.AccountList
import com.moneymanager.presenter.accounts.AccountRef
import com.moneymanager.presenter.accounts.AccountsPages
import com.moneymanager.presenter.accounts.AddAccountRef
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.leftOutByPerson
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.ui.components.AmountText
import com.moneymanager.ui.components.Empty
import com.moneymanager.ui.components.FilterBar
import com.moneymanager.ui.components.Folded
import com.moneymanager.ui.components.LinkRow
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.Section
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.components.rememberAsking
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent

/** How many assets of the total are shown before the rest is asked for. */
private const val TOTALS_SHOWN = 4

/** How the total is shown: its first assets or all of them, and what choosing one does. */
private class Totals(
    val all: Boolean,
    val onToggle: () -> Unit,
    val onChoose: (AssetKey) -> Unit,
)

@Composable
internal fun PaneScope.AccountListPane(pages: AccountsPages) {
    val result by readCached("accounts.list", pages, people) { pages.list(people) }
    var find by rememberSaveable { mutableStateOf("") }
    var emptyOpen by rememberSaveable { mutableStateOf(false) }
    var allTotals by rememberSaveable { mutableStateOf(false) }
    var asset by remember { mutableStateOf<AssetKey?>(null) }
    val asking = rememberAsking("accounts")
    ReadContent(result) { every ->
        val chosenAsset = asset?.let { key -> every.together.firstOrNull { it.asset == key } }
        val list = chosenAsset?.let { every.holding(it.asset) } ?: every
        LazyColumn(Modifier.padding(horizontal = if (Theme.smallScreen) 20.dp else 24.dp), verticalArrangement = Arrangement.Top) {
            item("heading") {
                PageHeading("Accounts", actions = listOf(PageAction("Add an account", writes = true) { open(AddAccountRef) }))
            }
            item("find") { FilterBar(find, { find = it }, "Find an account", Modifier.padding(vertical = 8.dp)) }
            if (chosenAsset != null) {
                item("only") {
                    TextAction(PageAction("Only : show all") { asset = null })
                }
            }
            val leftOut = leftOutByPerson(list.ownerless, list.othersOwned)
            items(leftOut.size) { Words(leftOut[it], style = Theme.type.small, color = Theme.colours.quiet) }
            if (find.isBlank()) {
                val delete: (List<Long>) -> Unit = { ids -> asking.ask { pages.delete(ids) } }
                val totals = Totals(allTotals, { allTotals = !allTotals }) { asset = it }
                wholeList(this@AccountListPane, list, emptyOpen, { emptyOpen = it }, totals, delete)
            } else {
                found(this@AccountListPane, list, find)
            }
        }
    }
}

private fun LazyListScope.wholeList(
    scope: PaneScope,
    list: AccountList,
    emptyOpen: Boolean,
    onEmpty: (Boolean) -> Unit,
    totals: Totals,
    onDelete: (List<Long>) -> Unit,
) {
    if (list.isEmpty) item { Empty("Add a file, and its account is here") }
    for (group in list.groups) {
        item("group ${group.title}") { Section(group.title, Modifier.padding(top = 14.dp)) {} }
        items(group.accounts.size) { AccountRow(scope, group.accounts[it]) }
    }
    if (list.together.isNotEmpty()) {
        item("together") {
            Section("Together", Modifier.padding(top = 18.dp)) {
                (if (totals.all) list.together else list.together.take(TOTALS_SHOWN)).forEach { total ->
                    AmountText(total.amount, Modifier.clickable(role = Role.Button) { totals.onChoose(total.asset) })
                }
                if (list.together.size > TOTALS_SHOWN) {
                    val more = list.together.size - TOTALS_SHOWN
                    TextAction(PageAction(if (totals.all) "Show fewer" else "$more more", run = totals.onToggle))
                }
            }
        }
    }
    if (list.empty.isNotEmpty()) {
        item("empty") {
            Folded("${list.empty.size} that are empty", emptyOpen, onEmpty, Modifier.padding(top = 10.dp)) {
                list.empty.forEach { AccountRow(scope, it) }
            }
        }
    }
    if (list.unused.isNotEmpty()) {
        item("unused") {
            val ids = list.unused.mapNotNull { (it.ref as? AccountRef)?.account }
            Section("${list.unused.size} of ours that are empty and unused", Modifier.padding(top = 18.dp)) {
                list.unused.forEach { AccountRow(scope, it) }
                LinkRow("Delete them", onClick = { onDelete(ids) }, writes = true)
            }
        }
    }
    if (list.others.isNotEmpty()) {
        item("others") {
            Words(
                "Others: shops, friends and the rest are found with Find an account",
                Modifier.padding(top = 18.dp, bottom = 12.dp),
                Theme.type.small,
                Theme.colours.quiet,
            )
        }
    }
}

private fun LazyListScope.found(
    scope: PaneScope,
    list: AccountList,
    find: String,
) {
    val ours = (list.groups.flatMap { it.accounts } + list.empty + list.unused).filter { it.matches(find) }
    val others = list.others.filter { it.matches(find) }
    if (ours.isEmpty() && others.isEmpty()) item { Empty("No account is called that") }
    items(ours.size) { AccountRow(scope, ours[it]) }
    if (others.isNotEmpty()) {
        item("found others") { Section("Others", Modifier.padding(top = 14.dp)) {} }
        items(others.size) { AccountRow(scope, others[it]) }
    }
}

@Composable
private fun AccountRow(
    scope: PaneScope,
    item: AccountItem,
) {
    ListRow(
        item.name,
        about = listOf(item.told, item.says).filter { it.isNotEmpty() }.joinToString("  ·  "),
        standing = item.standing,
        amounts = item.amounts,
        note = if (item.more > 0) "${item.more} more" else "",
        chosen = item.ref.isPageOf(scope.chosen),
        onClick = { scope.open(item.ref) },
    )
}

/** Whether [chosen] is this account's page, however it was opened. */
private fun PageRef.isPageOf(chosen: PageRef?): Boolean =
    if (this is AccountRef) (chosen as? AccountRef)?.account == account else this == chosen

package com.moneymanager.tui

import androidx.compose.runtime.Composable
import com.jakewharton.mosaic.layout.KeyEvent
import com.moneymanager.presenter.accounts.AccountItem
import com.moneymanager.presenter.accounts.AccountList
import com.moneymanager.presenter.core.PersonChoice
import com.moneymanager.presenter.core.filteredPeople
import com.moneymanager.presenter.core.leftOutByPerson

private class AccountsRead(
    val list: AccountList,
    val people: List<PersonChoice>,
    val chosen: Set<Long>,
)

internal val ACCOUNTS_KEYS =
    listOf(
        KeyBinding("/", "Find an account by name, number or owner"),
        KeyBinding("p", "Filter by person"),
        KeyBinding("a", "Only accounts that hold one asset"),
        KeyBinding("e", "Show empty, unused and other people's accounts"),
        KeyBinding("x", "Clear the filters"),
        KeyBinding("Enter", "Open the account"),
        KeyBinding("n", "Add an account"),
    )

@Composable
internal fun AccountsPlace(scope: PlaceScope) {
    val state = scope.session.accountsState
    val pages = scope.pages
    val chosen = pages.chosenPeople
    val read =
        read(pages.ledger, chosen) {
            val people = pages.people.people()
            val filtered = filteredPeople(chosen, people)
            AccountsRead(pages.accounts.list(filtered), people, filtered)
        }
    val value = read.value
    val width = scope.width
    val list = value?.list?.let { list -> state.asset?.let(list::holding) ?: list }

    fun lineOf(item: AccountItem): Line {
        val amounts = item.amounts.joinToString("  ") + if (item.more > 0) "  and ${item.more} more" else ""
        val name = listOf(item.name, item.told).filter(String::isNotEmpty).joinToString(" ")
        return Line(
            columns("  $name  ${item.says}".trimEnd(), amounts, width),
            key = item.ref,
            open = { scope.session.open(item.ref) },
        )
    }

    fun section(
        title: String,
        items: List<AccountItem>,
    ): List<Line> {
        val found = items.filter { it.matches(state.query) }
        return if (found.isEmpty()) emptyList() else listOf(heading("$title · ${found.size}")) + found.map(::lineOf)
    }

    val lines =
        if (list == null) {
            waitingLines(read)
        } else {
            // What is looked for is found wherever it is.
            val all = state.everything || state.query.isNotEmpty()
            val hidden = list.empty.size + list.unused.size + list.others.size
            buildList {
                list.groups.forEach { addAll(section(it.title, it.accounts)) }
                if (all) {
                    addAll(section("Empty", list.empty))
                    addAll(section("Unused", list.unused))
                    addAll(section("Others", list.others))
                }
                if (isEmpty()) add(note("No account matches."))
                if (state.query.isEmpty() && list.together.isNotEmpty()) {
                    add(heading("Together"))
                    list.together.forEach { add(Line(columns("", it.amount.toString(), width))) }
                }
                if (!all && hidden > 0) add(note("$hidden empty, unused or other: e shows them"))
            }
        }

    val filters =
        listOfNotNull(
            state.query.takeIf { it.isNotEmpty() }?.let { "find '$it'" },
            state.asset?.let { "one asset" },
            value?.chosen?.takeIf { it.isNotEmpty() }?.let { ids ->
                value.people.filter { it.id in ids }.joinToString(" and ") { it.name }
            },
        ).joinToString(" · ")
    val leftOut = list?.let { leftOutByPerson(it.ownerless, it.othersOwned).joinToString(". ") }.orEmpty()
    val header =
        listOfNotNull(
            heading(columns("Accounts", filters, width)),
            note(leftOut).takeIf { leftOut.isNotEmpty() },
        )

    fun keys(event: KeyEvent): Boolean {
        when (event.key) {
            "/" -> {
                scope.ask("Find an account", state.query) { state.query = it }
            }

            "p" -> {
                value?.let { current ->
                    scope.session.pick("People", current.people.map { it.id to it.name }, current.chosen) { pages.choosePeople(it) }
                }
            }

            "a" -> {
                value?.let { current ->
                    // Every asset that some account holds, whatever the filter leaves.
                    val assets =
                        (current.list.groups.flatMap { it.accounts } + current.list.empty + current.list.others)
                            .flatMap { it.balances.entries }
                            .associate { it.key to it.value.asset }
                    scope.session.pick("Asset", assets.entries.map { it.key to it.value }, setOfNotNull(state.asset), single = true) {
                        state.asset = it.singleOrNull()
                    }
                }
            }

            "e" -> {
                state.everything = !state.everything
            }

            "n" -> {
                if (!scope.locked) scope.addAccount()
            }

            "x" -> {
                state.query = ""
                state.asset = null
            }

            else -> {
                return false
            }
        }
        return true
    }

    Page(header, lines, state.cursor, width, scope.height, ::keys)
}

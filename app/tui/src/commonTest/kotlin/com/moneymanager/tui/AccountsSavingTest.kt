package com.moneymanager.tui

import com.moneymanager.domain.model.AccountIdentifier
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.presenter.accounts.AccountItem
import com.moneymanager.presenter.accounts.AccountPage
import com.moneymanager.presenter.accounts.AccountRef
import com.moneymanager.presenter.core.Place
import kotlin.test.Test
import kotlin.test.assertNotNull

private suspend fun Driver.items(): List<AccountItem> {
    val list = pages.accounts.list(emptySet())
    return list.groups.flatMap { it.accounts } + list.empty + list.unused + list.others
}

private suspend fun Driver.page(id: Long): AccountPage = assertNotNull(pages.accounts.account(id))

private suspend fun Driver.about(id: Long): List<String> =
    pages.accounts
        .about(id)
        ?.sections
        .orEmpty()
        .flatMap { it.lines }
        .map { it.value + " " + it.says }

private suspend fun Driver.add(name: String): Long {
    go(Place.ACCOUNTS, "Together")
    key("n")
    answer(name, to = "Name of the account")
    pick("Nobody", title = "Owner")
    saved("the account $name") { pages.accounts.named(name) != null }
    return assertNotNull(pages.accounts.named(name))
}

private suspend fun Driver.menu(
    account: Long,
    action: String,
) {
    session.goTo(Place.ACCOUNTS)
    session.openAccount(account)
    settle()
    val title = page(account).title
    see(title)
    key("m")
    pick(action, title = title)
}

private suspend fun Driver.addFact(
    account: Long,
    kind: String,
) {
    menu(account, "Add to it")
    pick(kind, title = "Add")
}

class AccountsSavingTest {
    @Test
    fun anAccountIsAddedRenamedToldAboutAndDeleted() =
        driven {
            val id = add("Widget account")
            menu(id, "Rename")
            answer("Gadget account", to = "Name")
            saved("the new name") { pages.accounts.named("Gadget account") == id }

            suspend fun says(words: String) {
                var seen = emptyList<String>()
                runCatching {
                    saved("'$words' about it") {
                        seen = about(id)
                        seen.any { it.contains(words, ignoreCase = true) }
                    }
                }.getOrElse { error("$words is not in $seen: ${controller.prompter.notice?.message}. ${text()}") }
            }

            suspend fun hasIdentifier(identifier: AccountIdentifier) {
                saved("the identifier $identifier") {
                    pages.accounts.about(id)?.sections.orEmpty().any { section ->
                        section.lines.any { it.move == TypedFact.AccountId(identifier) }
                    }
                }
            }

            addFact(id, "Another name")
            answer("Doohickey", to = "Another name")
            says("Doohickey")
            addFact(id, "Sort code and account number")
            answer("GB", to = "Country code")
            answer("00-11-22", to = "Sort code")
            answer("12345678", to = "Account number")
            hasIdentifier(AccountIdentifier.BankAccount(country = "GB", bankCode = "001122", number = "12345678"))
            addFact(id, "IBAN")
            answer("DE89370400440532013000", to = "IBAN")
            says("DE89")
            addFact(id, "Last four digits")
            answer("4321", to = "Last four")
            says("4321")
            // The words are also in the name of the choice before it.
            menu(id, "Add to it")
            pick("Account number", title = "Add", down = 1)
            answer("GB", to = "Country code")
            answer("R-99", to = "Account number")
            hasIdentifier(AccountIdentifier.AccountNumber(country = "GB", number = "R-99"))
            addFact(id, "Owner")
            pick("Somebody new", title = "Owner")
            answer("Sam Example", to = "Owner")
            says("Sam Example")
            addFact(id, "Any name like")
            answer("GIZMO.*", to = "Any name like")
            yes("It fits")
            says("GIZMO")
            addFact(id, "What an institution calls it")
            answer("Example Bank", to = "Institution")
            answer("Rainy day", to = "What it calls it")
            says("Rainy day")
            addFact(id, "Money goes through it")
            answer("PAYPRO .*", to = "statements write it")
            says("PAYPRO")
            addFact(id, "Detail")
            answer("Colour", to = "Detail")
            answer("Green", to = "Value")
            says("Green")

            menu(id, "About")
            see("Doohickey")
            enter("Doohickey")
            pick("Remove it")
            saved("the name to go") { about(id).none { "Doohickey" in it } }

            val other = add("Spare account")
            addFact(id, "Where fees go")
            pick("Spare account", title = "Fees go to")
            says("Spare account")
            addFact(id, "Location")
            pick("Paris", title = "Location")
            says("Paris")

            session.goTo(Place.ACCOUNTS)
            session.open(AboutRef(id))
            see("4321")
            enter("4321")
            pick("Move it to another account")
            pick("Spare account", title = "Move to")
            saved("the card to move") { about(other).any { "4321" in it } && about(id).none { "4321" in it } }

            menu(other, "Merge with another")
            enter("Merge with:")
            pick("Gadget account", title = "Merge with")
            enter("[Merge]")
            saved("the merge") { items().map { it.name }.let { "Spare account" !in it || "Gadget account" !in it } }

            val last = add("Unwanted account")
            menu(last, "Delete")
            saved("the account to go") { items().none { it.name == "Unwanted account" } }
        }

    @Test
    fun whatAnAccountIsWorthIsTyped() =
        driven {
            val held = items().filter { it.balances.isNotEmpty() }
            val id =
                assertNotNull(
                    held.firstNotNullOfOrNull { item ->
                        val account = (item.ref as AccountRef).account
                        account.takeIf { page(it).run { ours && assets.isNotEmpty() } }
                    },
                )
            val before = page(id).worth.size
            menu(id, "Say what it is worth")
            pick(page(id).assets.first().symbol, title = "Asset")
            answer("1234.56", to = "Worth in")
            answer("2026-11-30", to = "On")
            saved("the worth") { page(id).worth.size > before || page(id).worth.any { "1,234.56" in it.toString() } }
        }
}

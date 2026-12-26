package com.moneymanager.screens.terminal

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

private fun paid(
    to: String,
    amount: String = "10",
    asset: String = "GBP",
) = Paid("2024-02-01", "Top up $to", "Cash", to, amount, asset)

class AccountsPlaceTest {
    @Test
    fun keysThatArriveTogetherEachSeeTheOneBefore() =
        withLedger({
            it.addStatement(listOf(paid("Bank"), paid("Current"), paid("Shop")))
            it.addOwner("Alex", "Bank", "Current", "Shop")
        }) { ledgers ->
            terminal(ledgers) { _, _ ->
                screen { it.contains("Shop") }

                // Enter must open the account that the arrows moved to, even before the list redraws in between.
                pressTogether("ArrowDown", "ArrowDown", "ArrowDown", "Enter")
                val opened = screen { it.contains("Top up Shop") }
                assertFalse(opened.contains("Top up Bank"))
            }
        }

    @Test
    fun listsAccountsLiveAndFiltersThem() =
        withLedger { ledgers ->
            terminal(ledgers) { _, controller ->
                screen { it.contains("No account matches.") }

                // Saved after the place opened: the list follows the database.
                val open = checkNotNull(controller.database)
                open.ledger.database.addStatement(listOf(paid("Monzo Current"), paid("Kraken Wallet")))
                open.ledger.database.addOwner("Alex", "Monzo Current", "Kraken Wallet")
                screen { it.contains("Monzo Current") && it.contains("Kraken Wallet") }

                press("/")
                screen { it.contains("Find an account") }
                type("kraken")
                press("Enter")
                val filtered = screen { it.contains("find 'kraken'") }
                assertContains(filtered, "Kraken Wallet")
                assertFalse(filtered.contains("Monzo Current"))

                // While the filter is typed the keys are text: q doesn't quit.
                press("/")
                screen { it.contains("Find an account") }
                type("q")
                press("Enter")
                screen { it.contains("No account matches.") }

                press("x")
                screen { it.contains("Monzo Current") }
            }
        }

    @Test
    fun picksOwnersAndAssetsAndGroupsByOwner() =
        withLedger(
            {
                it.addStatement(listOf(paid("Monzo Current"), paid("Joint Savings"), paid("Kraken Wallet", "0.5", "BTC")))
                it.addOwner("Alice Smith", "Monzo Current", "Joint Savings")
                it.addOwner("Bob Jones", "Joint Savings", "Kraken Wallet")
            },
        ) { ledgers ->
            terminal(ledgers) { _, _ ->
                // Always grouped by who owns them; the joint account has a group of its own.
                val grouped = screen { it.contains("Bob Jones · 1") && it.contains("BTC") }
                val headings =
                    grouped.lines().map(String::trim).filter { it.contains(" · ") && !it.contains("help") }
                assertEquals(
                    listOf("Alice Smith · 1", "Alice Smith and Bob Jones · 1", "Bob Jones · 1"),
                    headings,
                )

                // Typing narrows the picker and Space ticks, as q is filter text there.
                press("p")
                screen { it.contains("People · any") }
                type("q")
                screen { it.contains("Nothing matches.") }
                press("Backspace")
                type("bob")
                press(" ")
                screen { it.contains("People · 1 picked") }
                press("Enter")
                val bobs = screen { !it.contains("Monzo Current") }
                assertContains(bobs, "Joint Savings")
                assertContains(bobs, "Kraken Wallet")

                press("p")
                pressCtrl('a')
                press("Enter")
                screen { it.contains("Monzo Current") }

                press("a")
                screen { it.contains("│ Asset") }
                type("btc")
                press("Enter")
                val holders = screen { it.contains("one asset") && !it.contains("Monzo Current") }
                assertContains(holders, "Kraken Wallet")
                press("x")
                screen { it.contains("Monzo Current") }
            }
        }
}

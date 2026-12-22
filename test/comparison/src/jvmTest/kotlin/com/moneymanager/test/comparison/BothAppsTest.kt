package com.moneymanager.test.comparison

import com.moneymanager.test.reimportoracle.OracleCorpus
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/** The same files give the same balances in both apps. */
class BothAppsTest {
    @Test
    fun every_scenario_gives_the_same_balances_in_both_apps() =
        runTest(timeout = 10.minutes) {
            val problems = Comparison(::oldBalances, newApp, NOT_YET, INTENDED).problems(OracleCorpus.ALL + OracleCorpus.MONZO_MARCUS)
            assertTrue(problems.isEmpty(), problems.joinToString("\n"))
        }

    @Test
    fun the_old_app_is_asked_for_the_balance_of_every_account_and_asset() =
        runTest(timeout = 10.minutes) {
            val balances = oldBalances(OracleCorpus.MONZO_JOINT)
            assertEquals(
                mapOf("Landlord" to "900", "Monzo" to "-1012.4", "Monzo Joint" to "100", "Tesco" to "12.4"),
                balances.holdings.associate { it.account to balances[it].plain() },
            )
            assertEquals(setOf("GBP"), balances.holdings.map { it.asset }.toSet())
        }

    @Test
    fun the_persons_account_patterns_are_replayed() =
        runTest(timeout = 10.minutes) {
            val gift = OracleCorpus.MONZO_JOINT.gift()
            val balances = requireNotNull(newApp.balances(Gift(gift.sources, gift.cards, mapOf("Groceries" to listOf("(?i:tesco)")))))
            assertEquals("12.4", balances[Holding("Groceries", "GBP")].plain())
            assertEquals("0", balances[Holding("Tesco", "GBP")].plain())
        }

    @Test
    fun accounts_of_a_program_that_is_only_compared_with_are_left_out() =
        runTest(timeout = 10.minutes) {
            val accounts = oldBalances(OracleCorpus.BINANCE_KOINLY).holdings.map { it.account }
            assertTrue(accounts.isNotEmpty())
            assertEquals(emptyList(), accounts.filter { it.startsWith("Koinly") })
        }
}

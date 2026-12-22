package com.moneymanager.test.comparison

import com.moneymanager.test.reimportoracle.OracleCorpus
import kotlinx.coroutines.test.runTest
import kotlin.io.path.createTempDirectory
import kotlin.io.path.exists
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
    fun the_persons_list_of_assets_says_what_another_code_means() =
        runTest(timeout = 10.minutes) {
            val gift = OracleCorpus.BINANCE_KOINLY.gift()
            val coin = ListedAsset("QQQ", "Test coin", isCurrency = false, aliases = listOf("BTC"))
            val replay = replayReadable(Gift(gift.sources, gift.cards, assets = listOf(coin)))
            assertTrue(replay.setAside.isEmpty(), "${replay.setAside}")
            assertEquals("0.22013392", requireNotNull(replay.balances)[Holding("Binance", "QQQ")].plain())
        }

    @Test
    fun the_replayed_ledger_can_be_kept_for_inspection() =
        runTest(timeout = 10.minutes) {
            val folder = createTempDirectory("replayed-ledger")
            val output = folder.resolve("replayed.db")
            try {
                val gift = OracleCorpus.MONZO_JOINT.gift()
                val replay = replayReadable(gift, output = kotlinx.io.files.Path(output.toString()), requireComplete = true)
                assertTrue(output.exists())
                assertTrue(replay.unread.isEmpty())
                assertEquals("12.4", requireNotNull(replay.balances)[Holding("Tesco", "GBP")].plain())
            } finally {
                output.toFile().delete()
                folder.toFile().delete()
            }
        }

    @Test
    fun accounts_of_a_program_that_is_only_compared_with_are_left_out() =
        runTest(timeout = 10.minutes) {
            val accounts = oldBalances(OracleCorpus.BINANCE_KOINLY).holdings.map { it.account }
            assertTrue(accounts.isNotEmpty())
            assertEquals(emptyList(), accounts.filter { it.startsWith("Koinly") })
        }
}

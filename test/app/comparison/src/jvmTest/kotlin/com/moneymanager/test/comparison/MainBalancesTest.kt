package com.moneymanager.test.comparison

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/** The same files give the balances that they give on `main`. */
class MainBalancesTest {
    @Test
    fun every_scenario_gives_the_balances_of_main() =
        runTest(timeout = 10.minutes) {
            val problems = Comparison(::mainBalances, newApp, NOT_YET, INTENDED).problems(Corpus.ALL + Corpus.MONZO_MARCUS)
            assertTrue(problems.isEmpty(), problems.joinToString("\n"))
        }
}

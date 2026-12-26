package com.moneymanager.screens.cli

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class ChecksCommandTest {
    @Test
    fun `with nothing to compare it says so and exits well`() =
        withFixture {
            val checks = mm("checks").data<ChecksJson>()

            assertEquals(emptyList(), checks.balances)
            assertEquals(listOf("Koinly"), checks.comparisons.map { it.title })
        }

    @Test
    fun `an account without statements has no breaks`() =
        withFixture {
            val checked = mm("checks", "--account", "Wallet").data<AccountChecksJson>()

            assertEquals("Wallet", checked.account.name)
            assertEquals(emptyList(), checked.checks)
        }

    @Test
    fun `a comparison that is not there is a usage error that lists those that are`() =
        withFixture {
            val run = mm("checks", "--comparison", "Nobody")

            assertEquals(ExitCodes.USAGE, run.exitCode)
            assertContains(run.stderr, "Koinly")
        }
}

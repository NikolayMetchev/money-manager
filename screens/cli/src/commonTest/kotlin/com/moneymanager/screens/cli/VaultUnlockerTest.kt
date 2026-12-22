package com.moneymanager.screens.cli

import com.moneymanager.credentialvault.testing.TEST_VAULT_PASSWORD
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private suspend fun Fixture.createVault(): String {
    val vault = fileVault(location)
    val path = checkNotNull(vault.defaultPath())
    vault.create(path, TEST_VAULT_PASSWORD)
    return path
}

class VaultUnlockerTest {
    @Test
    fun unlocksWithThePasswordFromTheEnvironment() =
        withFixture {
            createVault()

            val run = mm("unlock", env = mapOf(Console.VAULT_PASSWORD_ENV to TEST_VAULT_PASSWORD))

            assertEquals(ExitCodes.OK, run.exitCode, run.stderr)
            assertContains(run.stdout, "unlocked")
            assertFalse(TEST_VAULT_PASSWORD in run.stdout + run.stderr)
        }

    @Test
    fun unlocksWithThePasswordFromStdin() =
        withFixture {
            createVault()

            val run = mm("--vault-password-stdin", "unlock", input = listOf(TEST_VAULT_PASSWORD))

            assertEquals(ExitCodes.OK, run.exitCode, run.stderr)
            assertContains(run.stdout, "unlocked")
        }

    @Test
    fun aWrongSuppliedPasswordFailsInsteadOfHanging() =
        withFixture {
            createVault()

            val run = mm("unlock", env = mapOf(Console.VAULT_PASSWORD_ENV to "wrong one"))

            assertEquals(ExitCodes.NEEDS_ATTENTION, run.exitCode, run.stderr)
            assertContains(run.stderr, "wrong")
            assertFalse("wrong one" in run.stdout + run.stderr)
        }

    @Test
    fun withoutAPasswordOrATerminalTheRequestIsCancelledWithAHint() =
        withFixture {
            createVault()

            val run = mm("unlock")

            assertEquals(ExitCodes.NEEDS_ATTENTION, run.exitCode, run.stderr)
            assertContains(run.stderr, Console.VAULT_PASSWORD_ENV)
        }

    @Test
    fun promptsAgainAfterAWrongPassword() =
        withFixture {
            createVault()

            val run = mm("unlock", interactive = true, input = listOf("wrong one", TEST_VAULT_PASSWORD))

            assertEquals(ExitCodes.OK, run.exitCode, run.stderr)
            assertContains(run.stderr, "Wrong password.")
        }

    @Test
    fun offersToCreateAVaultAtTheDefaultPath() =
        withFixture {
            val path = checkNotNull(fileVault(location).defaultPath())

            val run = mm("unlock", interactive = true, input = listOf("y", "", TEST_VAULT_PASSWORD, TEST_VAULT_PASSWORD))

            assertEquals(ExitCodes.OK, run.exitCode, run.stderr)
            assertTrue(SystemFileSystem.exists(Path(path)))
        }

    @Test
    fun createsNothingWithoutATerminal() =
        withFixture {
            val path = checkNotNull(fileVault(location).defaultPath())

            val run = mm("unlock")

            assertEquals(ExitCodes.OK, run.exitCode, run.stderr)
            assertContains(run.stdout, "none")
            assertFalse(SystemFileSystem.exists(Path(path)))
        }
}

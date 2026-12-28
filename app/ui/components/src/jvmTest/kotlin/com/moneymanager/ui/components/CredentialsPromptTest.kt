@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.components

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.credentialvault.CredentialVaultLockedException
import com.moneymanager.credentialvault.StoredApiCredential
import com.moneymanager.credentialvault.VaultState
import com.moneymanager.credentialvault.bundleOrNull
import com.moneymanager.credentialvault.testing.TEST_VAULT_PASSWORD
import com.moneymanager.credentialvault.testing.inMemoryCredentialVault
import com.moneymanager.presenter.parts.PageAction
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

private const val REASON = "Download from Monzo"
private const val SLOW = 10_000L

class CredentialsPromptTest {
    private val monzo = StoredApiCredential(strategyName = "Monzo", token = "monzo-token", createdAtEpochMillis = 1)

    private suspend fun lockedVault(): CredentialVault {
        val vault = inMemoryCredentialVault()
        vault.create(checkNotNull(vault.defaultPath()), TEST_VAULT_PASSWORD)
        vault.update("setup") { it.withApiCredential(monzo) }
        vault.lock()
        return vault
    }

    /** The prompt and a button that asks [vault] for secrets, recording how that ended. */
    private fun ComposeUiTest.showPromptFor(
        vault: CredentialVault,
        choose: (suspend () -> String?)? = null,
        outcome: (Result<Unit>) -> Unit,
    ) {
        setContent {
            MoneyTheme {
                val scope = rememberCoroutineScope()
                CompositionLocalProvider(LocalVaultChooser provides choose) { CredentialsPrompt(vault) }
                TextAction(
                    PageAction("Need secrets") {
                        scope.launch { outcome(runCatching { vault.requireUnlocked(REASON) }.map { }) }
                    },
                )
            }
        }
        onNodeWithText("Need secrets").performClick()
        waitUntil(timeoutMillis = SLOW) { onAllNodesWithText(REASON).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun ComposeUiTest.type(
        label: String,
        value: String,
    ) {
        onNode(hasContentDescription(label)).performTextClearance()
        onNode(hasContentDescription(label)).performTextInput(value)
    }

    @Test
    fun a_locked_file_asks_for_the_password_and_refuses_a_wrong_one() =
        runComposeUiTest {
            val locked = lockedVault()
            var outcome: Result<Unit>? = null
            showPromptFor(locked) { outcome = it }

            type("Password", "wrong")
            onNodeWithText("Unlock").performClick()
            waitUntil(timeoutMillis = SLOW) { onAllNodesWithText("That password doesn't open it").fetchSemanticsNodes().isNotEmpty() }

            type("Password", TEST_VAULT_PASSWORD)
            onNodeWithText("Unlock").performClick()
            waitUntil(timeoutMillis = SLOW) { outcome != null }
            waitForIdle()

            assertEquals(true, outcome?.isSuccess)
            assertEquals(monzo, locked.bundleOrNull()?.apiCredential("Monzo"))
        }

    @Test
    fun without_a_file_one_is_made_where_it_is_offered() =
        runComposeUiTest {
            val vault = inMemoryCredentialVault()
            var outcome: Result<Unit>? = null
            showPromptFor(vault) { outcome = it }

            onNodeWithText("Make a credentials file").assertExists()
            type("Password", "new-password")
            type("Password again", "new-password")
            onNodeWithText("Create").performClick()
            waitUntil(timeoutMillis = SLOW) { outcome != null }
            waitForIdle()

            assertEquals(true, outcome?.isSuccess)
            assertEquals(
                VaultState.Unlocked(checkNotNull(vault.defaultPath()), checkNotNull(vault.bundleOrNull())),
                vault.state.value,
            )
        }

    @Test
    fun a_file_that_is_there_is_chosen_and_opened_where_a_new_one_is_offered() =
        runComposeUiTest {
            val vault = inMemoryCredentialVault()
            val elsewhere = "elsewhere.credentials"
            vault.create(elsewhere, TEST_VAULT_PASSWORD)
            vault.update("setup") { it.withApiCredential(monzo) }
            vault.bindToDatabase("another database")
            var outcome: Result<Unit>? = null
            showPromptFor(vault, choose = { elsewhere }) { outcome = it }

            onNodeWithText("Open an existing file…").performClick()
            waitUntil(timeoutMillis = SLOW) { onAllNodesWithText("Unlock your credentials").fetchSemanticsNodes().isNotEmpty() }
            type("Password", TEST_VAULT_PASSWORD)
            onNodeWithText("Unlock").performClick()
            waitUntil(timeoutMillis = SLOW) { outcome != null }
            waitForIdle()

            assertEquals(true, outcome?.isSuccess)
            assertEquals(VaultState.Unlocked(elsewhere, checkNotNull(vault.bundleOrNull())), vault.state.value)
            assertEquals(monzo, vault.bundleOrNull()?.apiCredential("Monzo"))
        }

    @Test
    fun without_a_chooser_the_path_of_a_file_that_is_there_is_typed() =
        runComposeUiTest {
            val vault = inMemoryCredentialVault()
            val elsewhere = "elsewhere.credentials"
            vault.create(elsewhere, TEST_VAULT_PASSWORD)
            vault.bindToDatabase("another database")
            var outcome: Result<Unit>? = null
            showPromptFor(vault) { outcome = it }

            onNodeWithText("Open an existing file…").performClick()
            type("File", elsewhere)
            type("Password", TEST_VAULT_PASSWORD)
            onNodeWithText("Unlock").performClick()
            waitUntil(timeoutMillis = SLOW) { outcome != null }
            waitForIdle()

            assertEquals(VaultState.Unlocked(elsewhere, checkNotNull(vault.bundleOrNull())), vault.state.value)
        }

    @Test
    fun cancelling_fails_the_request_and_leaves_no_file() =
        runComposeUiTest {
            val vault = inMemoryCredentialVault()
            var outcome: Result<Unit>? = null
            showPromptFor(vault) { outcome = it }

            onNodeWithText("Cancel").performClick()
            waitUntil(timeoutMillis = SLOW) { outcome != null }
            waitForIdle()

            assertIs<CredentialVaultLockedException>(outcome?.exceptionOrNull())
            assertIs<VaultState.NoFile>(vault.state.value)
        }
}

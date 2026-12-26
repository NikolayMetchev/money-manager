package com.moneymanager.screens.terminal

import com.moneymanager.credentialvault.testing.TEST_VAULT_PASSWORD
import kotlin.test.Test
import kotlin.test.assertContains

class SetUpPlaceTest {
    @Test
    fun showsTheDatabaseAndLocksAndUnlocksTheVault() =
        withLedger { ledgers ->
            terminal(ledgers) { host, _ ->
                screen(::databaseOpen)

                press("5")
                val setUp = screen { it.contains("Credentials file") }
                assertContains(setUp, ledgers.location)
                assertContains(setUp, "It has none.")
                assertContains(setUp, "None yet: v makes one at")

                val vault = host.vault
                vault.create(checkNotNull(vault.defaultPath()), TEST_VAULT_PASSWORD)
                screen { it.contains("Unlocked:") }
                press("v")
                val locked = screen { it.contains("Locked:") }
                assertContains(locked, "credentials locked · ? help")

                // The password is asked in a dialog.
                press("v")
                screen { it.contains("Unlock the credentials file") }
                type(TEST_VAULT_PASSWORD)
                press("Enter")
                screen { it.contains("Unlocked:") }
            }
        }
}

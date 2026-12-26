package com.moneymanager.screens.sources

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.core.strategy.FolderScanner
import com.moneymanager.core.strategy.HttpTransport
import com.moneymanager.core.strategy.SourceFile
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.credentialvault.testing.unlockedCredentialVault
import com.moneymanager.importfilesource.source.ImportFileSource
import com.moneymanager.pages.sources.Outside
import com.moneymanager.pages.sources.Runs
import com.moneymanager.pages.sources.SourcePages
import com.moneymanager.screens.frame.AppFrame
import com.moneymanager.tasks.TaskManager
import com.moneymanager.test.core.db.TEST_DEVICE
import com.moneymanager.test.core.db.testLedgers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlin.test.Test

private val SAVINGS =
    SourceFile(
        "savings.csv",
        listOf(
            "TransactionDate,Description,Value,AccountBalance,AccountName,AccountNumber",
            "20260901,Opening deposit,1000.00,1000.00,Saver,10000001",
            "20261001,Interest,3.00,1003.00,Saver,10000001",
        ).joinToString("\n").encodeToByteArray(),
    )

private val noFolders: suspend (String) -> ImportFileSource = { error("No folders") }

private fun ComposeUiTest.waitForText(text: String) =
    waitUntil(timeoutMillis = 30_000) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

class SourceScreensTest {
    @Test
    fun `a file that is added is reported and then listed with its rows`() =
        runBlocking {
            val ledgers = testLedgers()
            val ledger = ledgers.store.open(ledgers.location)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val vault: CredentialVault = unlockedCredentialVault()
                val runs =
                    Runs(
                        ledger,
                        { TEST_DEVICE },
                        TaskManager(scope),
                        Outside(vault, { HttpTransport { error("No server in this test") } }) { device ->
                            FolderScanner(ledger.database, noFolders, noFolders, device)
                        },
                    )
                val screens = SourceScreens(SourcePages(ledger.database) { TEST_DEVICE }, runs, vault)
                runComposeUiTest {
                    setContent { AppFrame(listOf(screens), changes = ledger.marks()) }
                    onAllNodesWithText("Sources").onFirst().performClick()
                    waitForText("Nothing has been added yet")

                    runs.addFiles(listOf(SAVINGS))
                    waitForText("What this will do")
                    onNodeWithText("What this will do").performClick()
                    waitForText("A new account")
                    onNode(hasScrollAction() and hasAnyDescendant(hasText("A new account", substring = true)))
                        .performScrollToNode(hasText("Add"))
                    onNodeWithText("Add").performClick()
                    waitForText("What this did")

                    onAllNodesWithText("savings.csv").onFirst().performClick()
                    waitForText("Every row was read")
                    waitForText("Opening deposit")
                }
            } finally {
                scope.cancel()
                ledger.close()
                ledgers.delete()
            }
        }
}

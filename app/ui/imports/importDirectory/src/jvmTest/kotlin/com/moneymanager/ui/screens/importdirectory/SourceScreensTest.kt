package com.moneymanager.ui.screens.importdirectory

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.credentialvault.testing.unlockedCredentialVault
import com.moneymanager.csvimporter.FolderScanner
import com.moneymanager.csvimporter.HttpTransport
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.importfilesource.ImportFileSource
import com.moneymanager.presenter.imports.Outside
import com.moneymanager.presenter.imports.Runs
import com.moneymanager.presenter.imports.SourcePages
import com.moneymanager.tasks.TaskManager
import com.moneymanager.test.database.TEST_DEVICE
import com.moneymanager.test.database.testLedgers
import com.moneymanager.ui.foundation.AppFrame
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

/** Forty rows, of which the thirty first can't be read. */
private val LONG_SAVINGS =
    SourceFile(
        "savings.csv",
        (
            listOf("TransactionDate,Description,Value,AccountBalance,AccountName,AccountNumber") +
                (1..40).map {
                    val day = if (it == 31) "not a date" else (20260900 + it % 28 + 1).toString()
                    "$day,Payment $it,1.00,$it.00,Saver,10000001"
                }
        ).joinToString("\n").encodeToByteArray(),
    )

private val noFolders: suspend (String) -> ImportFileSource = { error("No folders") }

private fun ComposeUiTest.waitForText(text: String) =
    waitUntil(timeoutMillis = 30_000) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

class SourceScreensTest {
    @Test
    fun `a file that is added is reported and then listed with its rows`() =
        shown(SAVINGS) {
            waitForText("Every row was read")
            waitForText("Opening deposit")
        }

    @Test
    fun `a link to a row opens the source there with the row marked and no filters`() =
        shown(LONG_SAVINGS, report = "Row 32 of savings.csv") {
            waitForText("Show earlier rows")
            waitForText("All rows")
            waitUntil(timeoutMillis = 30_000) {
                onAllNodes(isSelected() and hasAnyDescendant(hasText("not a date"))).fetchSemanticsNodes().isNotEmpty()
            }
            onNode(isSelected() and hasAnyDescendant(hasText("not a date"))).assertIsDisplayed()
            onNodeWithText("Show earlier rows").performScrollTo().performClick()
            waitForText("Payment 10")
        }

    /** Adds [file], confirms its report and opens the source from [report], or else from its list. */
    private fun shown(
        file: SourceFile,
        report: String? = null,
        test: ComposeUiTest.() -> Unit,
    ) = runBlocking {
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

                runs.addFiles(listOf(file))
                waitForText("What this will do")
                onNodeWithText("What this will do").performClick()
                waitForText("A new account")
                onNode(hasScrollAction() and hasAnyDescendant(hasText("A new account", substring = true)))
                    .performScrollToNode(hasText("Add"))
                onNodeWithText("Add").performClick()
                waitForText("What this did")

                if (report == null) {
                    onAllNodesWithText("savings.csv").onFirst().performClick()
                } else {
                    waitForText(report)
                    onNodeWithText(report).performClick()
                }
                test()
            }
        } finally {
            scope.cancel()
            ledger.close()
            ledgers.delete()
        }
    }
}

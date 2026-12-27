package com.moneymanager.ui.screens.importdirectory

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.apiimporter.HttpTransport
import com.moneymanager.credentialvault.testing.unlockedCredentialVault
import com.moneymanager.csvimporter.FolderScanner
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.importfilesource.ImportFileSource
import com.moneymanager.presenter.imports.Outside
import com.moneymanager.presenter.imports.RunState
import com.moneymanager.presenter.imports.Runs
import com.moneymanager.presenter.imports.SourcePages
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.tasks.TaskManager
import com.moneymanager.test.database.TEST_DEVICE
import com.moneymanager.test.database.testLedgers
import com.moneymanager.ui.foundation.AppFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.Test

private fun statement(
    name: String,
    vararg rows: String,
) = SourceFile(
    name,
    (listOf("TransactionDate,Description,Value,AccountBalance,AccountName,AccountNumber") + rows)
        .joinToString("\n")
        .encodeToByteArray(),
)

private val JANUARY =
    statement(
        "january.csv",
        "20260101,Opening deposit,1000.00,1000.00,Saver,10000001",
        "20260131,Interest,3.00,1003.00,Saver,10000001",
    )

// February is missing, and its balance says that money went out.
private val MARCH =
    statement(
        "march.csv",
        "20260301,Interest,3.00,793.60,Saver,10000001",
        "20260331,Interest,3.00,796.60,Saver,10000001",
    )

private val noFolders: suspend (String) -> ImportFileSource = { error("No folders") }

private fun ComposeUiTest.waitForText(text: String) =
    waitUntil(timeoutMillis = 30_000) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

private suspend fun Runs.add(file: SourceFile) {
    addFiles(listOf(file))
    val shown = state.first { it is RunState.Shown } as RunState.Shown
    val confirm: PageAction = checkNotNull(shown.view.confirm)
    confirm.run()
    state.first { it is RunState.Shown && it.view.confirm == null }
    dismiss()
}

private fun coverage(
    vararg files: SourceFile,
    test: suspend ComposeUiTest.() -> Unit,
) = runBlocking {
    val ledgers = testLedgers()
    val ledger = ledgers.store.open(ledgers.location)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    try {
        val vault = unlockedCredentialVault()
        val runs =
            Runs(
                ledger,
                { TEST_DEVICE },
                TaskManager(scope),
                Outside(vault, { HttpTransport { error("No server in this test") } }) { device ->
                    FolderScanner(ledger.database, noFolders, noFolders, device)
                },
            )
        files.forEach { runs.add(it) }
        val screens = SourceScreens(SourcePages(ledger.database) { TEST_DEVICE }, runs, vault)
        runComposeUiTest {
            setContent { AppFrame(listOf(screens), changes = ledger.marks()) }
            onAllNodesWithText("Sources").onFirst().performClick()
            waitForText("What is covered")
            onNodeWithText("What is covered").performClick()
            test()
        }
    } finally {
        scope.cancel()
        ledger.close()
        ledgers.delete()
    }
}

class CoverageScreensTest {
    @Test
    fun `with nothing added it says so`() =
        coverage {
            waitForText("Nothing has been added yet")
        }

    @Test
    fun `an account shows its bar and what is missing and a bar lists its sources`() =
        coverage(JANUARY, MARCH) {
            waitForText("Marcus")
            waitForText("February 2026 is missing. The balance says that 212.4 GBP went out")

            onNodeWithContentDescription("Bar of Marcus").performTouchInput { click(centerLeft) }
            waitForText("Sources of 1 January 2026")
            waitForText("january.csv")
            onAllNodesWithContentDescription("Add for Marcus", substring = true).onFirst().assertIsDisplayed()

            onNodeWithText("▸ Marcus").performClick()
            waitForText("▾ Marcus")

            onNodeWithText("By account").performClick()
            onNodeWithText("By strategy").performClick()
            waitForText("to 31 March")
        }

    @Test
    fun `a day of a bar is chosen with the arrow keys and Enter`() =
        coverage(JANUARY, MARCH) {
            waitForText("Marcus")
            val bar = onNodeWithContentDescription("Bar of Marcus", substring = true)
            bar.performSemanticsAction(SemanticsActions.RequestFocus)

            bar.performKeyInput { pressKey(Key.MoveHome) }
            waitForIdle()
            bar.performKeyInput { pressKey(Key.Enter) }

            waitForText("Sources of 1 January 2026")
        }
}

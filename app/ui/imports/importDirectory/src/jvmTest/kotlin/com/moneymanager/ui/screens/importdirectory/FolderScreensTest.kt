package com.moneymanager.ui.screens.importdirectory

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.apiimporter.HttpTransport
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.credentialvault.testing.unlockedCredentialVault
import com.moneymanager.importfilesource.ImportFileEntry
import com.moneymanager.importfilesource.ImportFileSource
import com.moneymanager.importfilesource.ImportSubfolder
import com.moneymanager.presenter.imports.FolderSources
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

/** Google Drive with one folder, in memory. */
private fun drive(ref: String): ImportFileSource =
    object : ImportFileSource {
        override suspend fun list(): List<ImportFileEntry> = emptyList()

        override suspend fun listSubfolders(): List<ImportSubfolder> =
            if (ref == "root") listOf(ImportSubfolder("statements-id", "Statements")) else emptyList()

        override suspend fun download(fileRef: String): ByteArray = error("Nothing to download")
    }

private fun ComposeUiTest.waitForText(text: String) =
    waitUntil(timeoutMillis = 30_000) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

private fun ComposeUiTest.choose(text: String) = onAllNodesWithText(text).onFirst().performClick()

class FolderScreensTest {
    @Test
    fun `a folder of Google Drive is chosen and its page has its settings`() =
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
                        Outside(vault, { HttpTransport { error("No server in this test") } }) { error("Not looked through") },
                    )
                val pages = SourcePages(ledger.database, FolderSources(::drive, ::drive)) { TEST_DEVICE }
                val screens = SourceScreens(pages, runs, vault)
                runComposeUiTest {
                    setContent { AppFrame(listOf(screens), changes = ledger.marks()) }
                    choose("Sources")
                    waitForText("Add a Google Drive folder…")
                    choose("Add a Google Drive folder…")
                    waitForText("My Drive")
                    choose("My Drive")
                    waitForText("Statements")
                    choose("Statements")
                    waitForText("Choose Statements")
                    onNodeWithText("Choose Statements").performClick()

                    waitForText("The folder")
                    choose("The folder")
                    waitForText("On Google Drive")
                    waitForText("Files are for")
                    onNodeWithText("Add without asking").performScrollTo().performClick()
                    onNodeWithText("Remove…").performScrollTo().performClick()
                    waitForText("Stop looking in Statements?")
                    onNodeWithText("Remove").performClick()
                    waitForText("Nothing has been added yet")
                }
            } finally {
                scope.cancel()
                ledger.close()
                ledgers.delete()
            }
        }
}

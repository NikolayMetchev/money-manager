package com.moneymanager.ui.screens.importdirectory

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.importfilesource.ImportFileEntry
import com.moneymanager.importfilesource.ImportFileSource
import com.moneymanager.importfilesource.ImportSubfolder
import com.moneymanager.presenter.imports.FolderSources
import com.moneymanager.test.di.unlockedVault
import com.moneymanager.test.di.withTestGraph
import com.moneymanager.ui.foundation.AppFrame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test

/** Google Drive with two folders, in memory. */
private fun drive(ref: String): ImportFileSource =
    object : ImportFileSource {
        override suspend fun list(): List<ImportFileEntry> = emptyList()

        override suspend fun listSubfolders(): List<ImportSubfolder> =
            if (ref ==
                "root"
            ) {
                listOf(ImportSubfolder("archive-id", "Archive"), ImportSubfolder("statements-id", "Statements"))
            } else {
                emptyList()
            }

        override suspend fun download(fileRef: String): ByteArray = error("Nothing to download")
    }

private fun ComposeUiTest.waitForText(text: String) =
    waitUntil(timeoutMillis = 30_000) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

private fun ComposeUiTest.choose(text: String) = onAllNodesWithText(text).onFirst().performClick()

class FolderScreensTest {
    @Test
    fun `a folder of Google Drive is chosen and its page has its settings`() =
        runBlocking {
            withTestGraph(dispatcher = Dispatchers.Default, folders = FolderSources(::drive, ::drive)) {
                val vault = unlockedVault()
                val pages = sources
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
                    onNodeWithText("It is another Drive folder now…").performScrollTo().performClick()
                    waitForText("My Drive")
                    choose("My Drive")
                    waitForText("Archive")
                    choose("Archive")
                    waitForText("Choose Archive")
                    onNodeWithText("Choose Archive").performClick()
                    waitForText("Is it here?")
                    onNodeWithText("It is here").performClick()
                    waitForText("My Drive/Archive")
                    onNodeWithText("Remove…").performScrollTo().performClick()
                    waitForText("Stop looking in My Drive/Archive?")
                    onNodeWithText("Remove").performClick()
                    waitForText("Nothing has been added yet")
                }
            }
        }
}

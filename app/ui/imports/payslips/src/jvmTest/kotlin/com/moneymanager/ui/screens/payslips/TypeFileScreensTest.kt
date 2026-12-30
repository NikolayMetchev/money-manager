package com.moneymanager.ui.screens.payslips

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.csvimporter.fileChecksum
import com.moneymanager.csvimporter.keptFile
import com.moneymanager.importer.keep
import com.moneymanager.importer.rememberNotAdded
import com.moneymanager.importfilesource.ImportFileEntry
import com.moneymanager.importfilesource.ImportFileSource
import com.moneymanager.importfilesource.ImportSubfolder
import com.moneymanager.pdf.testing.PdfText
import com.moneymanager.pdf.testing.minimalPdf
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.imports.DriveChoice
import com.moneymanager.presenter.imports.FolderSources
import com.moneymanager.sampledata.SampleSize
import com.moneymanager.sampledata.generateSampleData
import com.moneymanager.test.di.unlockedVault
import com.moneymanager.test.di.withTestGraph
import com.moneymanager.ui.foundation.AppFrame
import com.moneymanager.ui.screens.importdirectory.SourceScreens
import com.moneymanager.ui.screens.todo.ToDoScreens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

private val NOW = Instant.parse("2026-12-20T00:00:00Z")

// An invented scan that no strategy reads.
private val SCAN =
    minimalPdf(
        PdfText(40, 700, "Payslip   Example Widgets Limited"),
        PdfText(40, 670, "Pay Day 18/12/2026"),
        PdfText(40, 640, "S4lary   1O00.O0"),
    )

private fun ComposeUiTest.waitForText(text: String) =
    waitUntil(timeoutMillis = 30_000) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

private fun ComposeUiTest.click(text: String) {
    waitForText(text)
    onAllNodes(hasText(text, substring = true) and hasClickAction()).onFirst().performClick()
}

class TypeFileScreensTest {
    @Test
    fun `a cancelled Drive download can be retried and typed from its folder`() = typeDriveFile(Place.SOURCES, retry = true)

    @Test
    fun `a locked vault can be unlocked to type a Drive PDF from To do`() = typeDriveFile(Place.TO_DO)

    private fun typeDriveFile(
        place: Place,
        retry: Boolean = false,
    ) = runBlocking {
        val cancelDownload = CompletableDeferred<Unit>()
        var downloads = 0
        var requestCredentials: suspend () -> Unit = {}
        val drive =
            object : ImportFileSource {
                override suspend fun list(): List<ImportFileEntry> = emptyList()

                override suspend fun listSubfolders(): List<ImportSubfolder> = emptyList()

                override suspend fun download(fileRef: String): ByteArray {
                    assertEquals("scan-id", fileRef)
                    requestCredentials()
                    if (++downloads == 1 && retry) {
                        cancelDownload.await()
                        throw CancellationException("Simulated cancelled sign-in")
                    }
                    return SCAN
                }
            }
        val folders = FolderSources(local = { error("No local folder") }, drive = { drive })
        withTestGraph(now = NOW, dispatcher = Dispatchers.Default, folders = folders) { database ->
            generateSampleData(database, SampleSize(0), seed = 1, now = NOW)
            sources.folders.addDrive(DriveChoice("folder-id", "Payslips"))
            val folder =
                sources
                    .list()
                    .folders
                    .single { it.driveId == "folder-id" }
                    .id
            database.rememberNotAdded(
                folder,
                "scan-id",
                "scan.pdf",
                "remote:1",
                fileChecksum(SCAN),
                "0".repeat(64),
                "No strategy fits this file",
            )
            val vault = unlockedVault()
            if (place == Place.TO_DO) {
                vault.lock()
                requestCredentials = { vault.requireUnlocked("Connect to Google Drive") }
            }
            val screens = listOf(SourceScreens(sources, runs, vault), PayScreens(pay, why), ToDoScreens(toDo, toDoSaves, runs))
            runComposeUiTest {
                setContent { AppFrame(screens, place, changes = ledger.marks()) }
                if (place == Place.SOURCES) {
                    waitForText("Search sources")
                    onNodeWithContentDescription("Search sources").performTextInput("scan.pdf")
                    click("The folder")
                } else {
                    click("1 file not added")
                }
                waitForText("Try again")
                waitForText("Leave it out")
                click("Type it as a payslip or P60")
                if (place == Place.TO_DO) {
                    waitForText("Unlock your credentials")
                    onNodeWithContentDescription("Password").performTextInput("test password")
                    onAllNodes(hasText("Unlock") and hasClickAction()).onFirst().performClick()
                }
                if (retry) {
                    waitForText("Opening the PDF from Google Drive")
                    cancelDownload.complete(Unit)
                    waitForText("Opening the PDF from Google Drive was cancelled")
                    click("Try again")
                }
                waitForText("scan.pdf · 1 of 1")
                onAllNodes(hasText("Preview") and hasClickAction()).onFirst().performScrollTo().performClick()
                waitForText("will be added")
                onAllNodes(hasText("Type this payslip") and hasClickAction()).onLast().performClick()
                waitUntil(timeoutMillis = 30_000) {
                    runBlocking {
                        sources.folders
                            .folder(folder)
                            ?.files
                            ?.singleOrNull()
                            ?.path == "scan.pdf"
                    }
                }
            }
            assertTrue(checkNotNull(sources.folders.folder(folder)).notAdded.isEmpty())
        }
    }

    @Test
    fun `a file that nothing reads is typed in the form of pay and saved against it`() =
        runBlocking {
            withTestGraph(now = NOW, dispatcher = Dispatchers.Default) {
                generateSampleData(ledger.database, SampleSize(0), seed = 1, now = NOW)
                ledger.database.keep(listOf(keptFile(SourceFile("scan.pdf", SCAN), NOW)))
                val vault = unlockedVault()
                val screens =
                    listOf(
                        SourceScreens(sources, runs, vault),
                        PayScreens(pay, why),
                    )
                runComposeUiTest {
                    setContent { AppFrame(screens, changes = ledger.marks()) }
                    onAllNodesWithText("Sources").onFirst().performClick()
                    click("scan.pdf")
                    waitForText("Nothing recognises this file")
                    click("Type it as a payslip or P60")
                    waitForText("Type this payslip")
                    waitForText("18 December 2026")
                    waitForText("scan.pdf · 1 of 1")

                    click("P60")
                    waitForText("Type this P60")
                    click("Payslip")
                    waitForText("Type this payslip")
                    waitForText("Preview")

                    onAllNodes(hasText("Preview") and hasClickAction()).onFirst().performScrollTo().performClick()
                    waitForText("will be added")
                    onAllNodes(hasText("Type this payslip") and hasClickAction()).onLast().performClick()
                    waitForText("Every row was read")
                    waitForText("Typed by hand: page 1")
                }
            }
        }
}

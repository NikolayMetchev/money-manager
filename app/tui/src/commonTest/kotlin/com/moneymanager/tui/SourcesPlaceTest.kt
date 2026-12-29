package com.moneymanager.tui

import com.moneymanager.files.writeText
import com.moneymanager.importfilesource.ImportFileEntry
import com.moneymanager.importfilesource.ImportFileSource
import com.moneymanager.importfilesource.ImportSubfolder
import com.moneymanager.presenter.imports.FolderSources
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.uuid.Uuid

class SourcesPlaceTest {
    @Test
    fun importsTheDirectoriesAndListsWhatNeedsAPerson() {
        val folder = Path(SystemTemporaryDirectory, "mm-terminal-folder-${Uuid.random()}")
        SystemFileSystem.createDirectories(folder)
        writeText(Path(folder, "unknown.csv"), "Foo,Bar\n1,2\n")
        try {
            withLedger { ledgers ->
                terminal(ledgers) { _, _ ->
                    screen(::databaseOpen)

                    press("7")
                    screen { it.contains("No sources.") }
                    press("f")
                    screen { it.contains("Path of the folder to import from") }
                    type(folder.toString())
                    press("Enter")
                    val report = screen { it.contains("needs you") }
                    assertContains(report, "unknown.csv isn't added")
                    assertContains(report, "Leave this file out")

                    // The report outlives the place: another place and back still shows it.
                    press("2")
                    screen { !it.contains("needs you") }
                    press("7")
                    screen { it.contains("unknown.csv isn't added") }
                }
            }
        } finally {
            SystemFileSystem.list(folder).forEach { SystemFileSystem.delete(it) }
            SystemFileSystem.delete(folder)
        }
    }

    @Test
    fun aFileThatNothingReadsIsReadAsAStrategyOrLeftOut() {
        val folder = Path(SystemTemporaryDirectory, "mm-terminal-folder-${Uuid.random()}")
        SystemFileSystem.createDirectories(folder)
        writeText(Path(folder, "unknown.csv"), "Foo,Bar\n1,2\n")
        try {
            withLedger { ledgers ->
                terminal(ledgers) { _, _ ->
                    screen(::databaseOpen)
                    press("7")
                    screen { it.contains("No sources.") }
                    press("a")
                    screen { it.contains("Path of the file to add") }
                    type(Path(folder, "unknown.csv").toString())
                    press("Enter")
                    screen { it.contains("needs you") }
                    press("Escape")
                    screen { it.contains("unknown.csv") && !it.contains("needs you") }
                    press("Enter")
                    val page = screen { it.contains("Nothing recognises this file.") }
                    assertContains(page, "s read it as")
                    assertContains(page, "x leave it out")
                    press("x")
                    screen { it.contains("It is left out.") }
                }
            }
        } finally {
            SystemFileSystem.list(folder).forEach { SystemFileSystem.delete(it) }
            SystemFileSystem.delete(folder)
        }
    }

    @Test
    fun aFolderHasAPageWithItsSettings() {
        val folder = Path(SystemTemporaryDirectory, "mm-terminal-folder-${Uuid.random()}")
        SystemFileSystem.createDirectories(folder)
        writeText(Path(folder, "unknown.csv"), "Foo,Bar\n1,2\n")
        try {
            withLedger { ledgers ->
                terminal(ledgers) { _, _ ->
                    screen(::databaseOpen)
                    press("7")
                    screen { it.contains("No sources.") }
                    press("f")
                    screen { it.contains("Path of the folder to import from") }
                    type(folder.toString())
                    press("Enter")
                    screen { it.contains("needs you") }
                    press("Escape")
                    screen { it.contains("1 can't be read") }
                    press("Enter")
                    val page = screen { it.contains("Files are for") }
                    assertContains(page, "unknown.csv")
                    assertContains(page, "It asks before adding")

                    press("u")
                    screen { it.contains("added without asking") }
                    press("l")
                    screen { it.contains("Leave out") }
                    press(" ")
                    press("Enter")
                    screen { it.contains("Left out") }
                    press("m")
                    screen { it.contains("Path of the folder now") }
                    type(folder.toString())
                    press("Enter")
                    screen { it.contains("Is it here?") }
                    press("y")
                    screen { !it.contains("Is it here?") }
                    press("x")
                    screen { it.contains("Stop looking in") }
                    press("y")
                    screen { it.contains("No sources.") }
                }
            }
        } finally {
            SystemFileSystem.list(folder).forEach { SystemFileSystem.delete(it) }
            SystemFileSystem.delete(folder)
        }
    }

    @Test
    fun aFolderOfGoogleDriveIsShownByItsWholePath() =
        withLedger { ledgers ->
            terminal(ledgers, folders = FolderSources(::drive, ::drive)) { _, _ ->
                screen(::databaseOpen)
                press("7")
                screen { it.contains("No sources.") }
                press("g")
                screen { it.contains("Folder of Google Drive to import from") }
                type("My Drive")
                press("Enter")
                screen { it.contains("to import from (My Drive)") }
                type("Statements/")
                press("Enter")
                screen { it.contains("to import from (My Drive/Statements)") }
                type("Up")
                press("Enter")
                screen { it.contains("to import from (My Drive)") }
                type("Statements/")
                press("Enter")
                screen { it.contains("Choose Statements") }
                type("Choose")
                press("Enter")
                screen { it.contains("Nothing is new") }
                press("Escape")
                screen { it.contains("My Drive/Statements") && it.contains("0 files · on Google Drive") }
                press("Enter")
                screen { it.contains("Files are for") }
                press("m")
                screen { it.contains("Which folder is it?") }
                type("My Drive")
                press("Enter")
                screen { it.contains("Which folder is it? (My Drive)") }
                type("Archive/")
                press("Enter")
                screen { it.contains("Choose Archive") }
                type("Choose")
                press("Enter")
                screen { it.contains("Is it here?") }
                press("y")
                screen { it.contains("My Drive/Archive") && !it.contains("Is it here?") }
            }
        }

    @Test
    fun aLockedDatabaseDoesNotOfferToSaveAReport() =
        withLedger({ it.addStatement(listOf(Paid("2026-03-01", "Coffee", "Monzo", "Cafe", "3.50"))) }) { ledgers ->
            terminal(ledgers) { _, controller ->
                screen(::databaseOpen)
                press("7")
                screen { it.contains("statement.csv") }
                press("Enter")
                screen { it.contains("Read with") }
                press("x")
                screen { it.contains("y Remove") }

                val ledger =
                    checkNotNull(
                        controller.database
                            ?.opened
                            ?.databases
                            ?.current
                            ?.value,
                    )
                ledger.lockWrites("A newer copy is in the cloud")

                assertFalse(screen { it.contains("editing locked") }.contains("y Remove"))
            }
        }

    @Test
    fun aSignInUrlStaysOnScreenUntilDismissed() =
        withLedger { ledgers ->
            terminal(ledgers) { _, controller ->
                screen(::databaseOpen)
                controller.prompter.inform("Sign in to Google", "Open this URL:\nhttps://accounts.example.com/o/oauth2/auth?client_id=abc")
                assertContains(screen { it.contains("Sign in to Google") }, "https://accounts.example.com/o/oauth2/auth?client_id=abc")
                // Every key goes to the dialog until it is closed.
                press("3")
                assertContains(screen(), "Sign in to Google")
                press("Escape")
                assertFalse(screen { !it.contains("Sign in to Google") }.contains("client_id"))
            }
        }

    @Test
    fun wrapBreaksAtSpacesAndMidWordOnlyWhenItMust() {
        assertEquals(listOf("open this", "URL:", "https://a.", "example/x"), wrap("open this URL:\nhttps://a.example/x", 10))
        assertEquals(listOf(""), wrap("", 10))
    }
}

/** Google Drive with two empty folders, in memory. */
private fun drive(ref: String): ImportFileSource =
    object : ImportFileSource {
        override suspend fun list(): List<ImportFileEntry> = emptyList()

        override suspend fun listSubfolders(): List<ImportSubfolder> =
            if (ref == "root") {
                listOf(ImportSubfolder("archive-id", "Archive"), ImportSubfolder("statements-id", "Statements"))
            } else {
                emptyList()
            }

        override suspend fun download(fileRef: String): ByteArray = error("Nothing to download")
    }

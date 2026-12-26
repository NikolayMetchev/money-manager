package com.moneymanager.pages.sources

import com.moneymanager.core.db.Ledger
import com.moneymanager.core.model.Device
import com.moneymanager.core.queries.SourceState
import com.moneymanager.core.strategy.FolderScanner
import com.moneymanager.core.strategy.HttpTransport
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.credentialvault.testing.unlockedCredentialVault
import com.moneymanager.importfilesource.source.ImportFileEntry
import com.moneymanager.importfilesource.source.ImportFileSource
import com.moneymanager.importfilesource.source.ImportSubfolder
import com.moneymanager.tasks.TaskManager
import com.moneymanager.test.core.db.TEST_DEVICE
import com.moneymanager.test.core.db.testLedgers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val OTHER_DEVICE = Device("9".repeat(32), "Kitchen laptop")

/** Folders on a disk and on Google Drive, in memory. A folder's id and a file's are their paths. */
private class Disk {
    val files = mutableMapOf<String, ByteArray>()
    var downloads = 0

    fun put(
        path: String,
        text: String,
    ) {
        files[path] = text.encodeToByteArray()
    }

    fun open(ref: String): ImportFileSource =
        object : ImportFileSource {
            val under = if (ref == "root") "" else "$ref/"

            override suspend fun list(): List<ImportFileEntry> =
                files.keys
                    .asSequence()
                    .filter { it.startsWith(under) && '/' !in it.removePrefix(under) }
                    .sorted()
                    .map { ImportFileEntry(it, it.removePrefix(under), null) }
                    .toList()

            override suspend fun listSubfolders(): List<ImportSubfolder> =
                files.keys
                    .asSequence()
                    .filter { it.startsWith(under) && '/' in it.removePrefix(under) }
                    .map { it.removePrefix(under).substringBefore('/') }
                    .distinct()
                    .sorted()
                    .map { ImportSubfolder("$under$it", it) }
                    .toList()

            override suspend fun download(fileRef: String): ByteArray {
                downloads++
                return files.getValue(fileRef)
            }
        }
}

private class Folders(
    val ledger: Ledger,
    scope: CoroutineScope,
    vault: CredentialVault,
    val disk: Disk,
) {
    private val sources = FolderSources({ disk.open(it) }, { disk.open(it) })
    val pages = SourcePages(ledger.database, sources) { TEST_DEVICE }
    val settings get() = pages.folders
    val runs =
        Runs(
            ledger,
            { TEST_DEVICE },
            TaskManager(scope),
            Outside(vault, { HttpTransport { error("No server in this test") } }) { device ->
                FolderScanner(ledger.database, { disk.open(it) }, { disk.open(it) }, device)
            },
        )

    suspend fun report(what: () -> Unit): ReportView = (after(what) as? RunState.Shown)?.view ?: error("No report")

    suspend fun after(what: () -> Unit): RunState {
        val before = runs.state.value
        what()
        return runs.state.first { it !== before && it !is RunState.Working }
    }

    suspend fun addLocal(path: String = "bank"): Long {
        settings.addLocal(path)
        return pages
            .list()
            .folders
            .first { it.localPath == path }
            .id
    }

    suspend fun page(folder: Long): FolderPage = assertNotNull(settings.folder(folder))

    suspend fun lookAndAdd() {
        val view = report { runs.lookForNew() }
        report { view.confirm.press() }
        runs.dismiss()
    }
}

private fun folders(test: suspend Folders.() -> Unit) =
    runTest {
        val ledgers = testLedgers()
        val ledger = ledgers.store.open(ledgers.location)
        try {
            withTasks { Folders(ledger, it, unlockedCredentialVault(), Disk()).test() }
        } finally {
            ledger.close()
            ledgers.delete()
        }
    }

private val SAVINGS_TEXT = SAVINGS.bytes.decodeToString()

class FoldersTest {
    @Test
    fun `a folder lists its files and those it cannot read`() =
        folders {
            disk.put("bank/2026/savings.csv", SAVINGS_TEXT)
            disk.put("bank/notes.csv", "Foo,Bar\n1,2\n")
            val folder = addLocal()
            lookAndAdd()

            val page = page(folder)

            assertEquals("bank", page.name)
            assertTrue("1 file in use" in page.about, page.about)
            assertTrue("1 September to 1 October 2026" in page.about, page.about)
            assertEquals(listOf("2026/savings.csv"), page.files.map { it.path })
            assertEquals(listOf("notes.csv"), page.notAdded.map { it.path })
            assertEquals(listOf("2026"), page.inside)
            assertEquals(listOf("" to "the account they name", "2026" to "as above"), page.accounts.map { it.path to it.says })
            val group = sourceGroups(pages.list()).single()
            assertEquals(folder, group.folder)
            assertEquals("1 can't be read", group.standing)
        }

    @Test
    fun `what is left out is not new until it is included again`() =
        folders {
            disk.put("bank/old/savings.csv", SAVINGS_TEXT)
            disk.put("bank/notes.csv", "Foo,Bar\n1,2\n")
            val folder = addLocal()
            report { runs.lookForNew() }.dismiss.run()

            settings.leaveOut(folder, "notes.csv")
            settings.leaveOut(folder, "old")

            val page = page(folder)
            assertEquals(listOf("notes.csv", "old"), page.leftOut)
            assertTrue(page.notAdded.isEmpty())
            assertEquals("Nothing is new", (after { runs.lookForNew() } as RunState.Message).says)
            assertEquals(
                "2 left out",
                sourceGroups(pages.list())
                    .first()
                    .standing
                    .substringAfterLast("·")
                    .trim(),
            )

            settings.include(folder, "old")
            val view = report { runs.lookForNew() }
            assertTrue(view.sections.any { it.title == "2 payments are added" }, view.toString())
        }

    @Test
    fun `the account of a folder inside it is set and taken away again`() =
        folders {
            disk.put("bank/joint/savings.csv", SAVINGS_TEXT)
            val folder = addLocal()
            lookAndAdd()
            val choices = page(folder).choices
            val account = choices.firstOrNull { it.second == "Marcus" }?.first ?: error(choices.toString())

            settings.setAccount(folder, "joint", account)
            assertEquals(
                listOf("" to "the account they name", "joint" to "Marcus"),
                page(folder).accounts.map { it.path to it.says },
            )

            settings.setAccount(folder, "joint", null)
            assertEquals("as above", page(folder).accounts.last().says)
        }

    @Test
    fun `a folder added without asking reports afterwards and can be undone`() =
        folders {
            disk.put("bank/savings.csv", SAVINGS_TEXT)
            val folder = addLocal()
            settings.setUnasked(folder, true)

            val view = report { runs.lookForNew() }

            assertEquals("What this did", view.title)
            assertEquals(
                SourceState.IN_USE,
                pages
                    .list()
                    .sources
                    .single()
                    .state,
            )
            assertNull(view.confirm)
            val undone = report { view.undo.press() }
            assertEquals("What undoing it did", undone.title)
        }

    @Test
    fun `downloading again fetches every file and keeps what was removed removed`() =
        folders {
            disk.put("bank/savings.csv", SAVINGS_TEXT)
            val folder = addLocal()
            lookAndAdd()
            val before = disk.downloads

            val again = after { runs.downloadAgain(folder) }
            assertEquals("Nothing is new", (again as? RunState.Message)?.says, (again as? RunState.Shown)?.view.toString())
            assertTrue(disk.downloads > before)

            val key =
                pages
                    .list()
                    .sources
                    .single()
                    .key
            val removing = report { runs.remove(setOf(key)) }
            report { removing.confirm.press() }
            runs.dismiss()
            assertEquals("Nothing is new", (after { runs.downloadAgain(folder) } as RunState.Message).says)
            assertEquals(
                SourceState.REMOVED,
                pages
                    .list()
                    .sources
                    .single()
                    .state,
            )
        }

    @Test
    fun `a file that could not be read is tried again when asked`() =
        folders {
            disk.put("bank/notes.csv", "Foo,Bar\n1,2\n")
            val folder = addLocal()
            report { runs.lookForNew() }.dismiss.run()

            val again = report { runs.lookForNew(setOf(folder), setOf("notes.csv")) }

            assertEquals(1, again.questions.size)
        }

    @Test
    fun `a folder of Google Drive is browsed and added and looked through`() =
        folders {
            disk.put("statements/2026/savings.csv", SAVINGS_TEXT)
            assertTrue(settings.drive)
            val found = settings.driveFolders(DRIVE_ROOTS.first().id)
            assertEquals(listOf("statements"), found.map { it.name })

            settings.addDrive(found.single())
            settings.addDrive(found.single())
            val folder =
                pages
                    .list()
                    .folders
                    .single()
                    .id
            lookAndAdd()

            val page = page(folder)
            assertEquals(FolderPlace.DRIVE, page.place)
            assertTrue(page.about.startsWith("On Google Drive"), page.about)
            assertEquals(listOf("2026/savings.csv"), page.files.map { it.path })
        }

    @Test
    fun `a moved folder says how many of its files are there`() =
        folders {
            disk.put("bank/savings.csv", SAVINGS_TEXT)
            val folder = addLocal()
            lookAndAdd()
            disk.put("elsewhere/savings.csv", SAVINGS_TEXT)

            assertEquals(Relocation(1, 1), settings.relocation(folder, "elsewhere"))
            assertEquals("0 of 1 are here", settings.relocation(folder, "nothing").says)
            settings.move(folder, "elsewhere")

            assertEquals(
                "elsewhere",
                pages
                    .list()
                    .folders
                    .single()
                    .localPath,
            )
            assertEquals("Nothing is new", (after { runs.lookForNew() } as RunState.Message).says)
        }

    @Test
    fun `a folder of another device is listed and can be taken over`() =
        folders {
            val elsewhere = SourcePages(ledger.database) { OTHER_DEVICE }
            elsewhere.folders.addLocal("/home/jo/bank")
            val folder =
                pages
                    .list()
                    .folders
                    .single()
                    .id

            val page = page(folder)
            assertEquals(FolderPlace.ELSEWHERE, page.place)
            assertTrue(!page.canLook)
            assertEquals("on Kitchen laptop", sourceGroups(pages.list()).single().standing)

            settings.move(folder, "bank")

            assertEquals(FolderPlace.HERE, page(folder).place)
        }

    @Test
    fun `removing a folder keeps what came from it`() =
        folders {
            disk.put("bank/savings.csv", SAVINGS_TEXT)
            val folder = addLocal()
            lookAndAdd()

            settings.remove(folder)

            assertNull(settings.folder(folder))
            assertEquals(
                SourceState.IN_USE,
                pages
                    .list()
                    .sources
                    .single()
                    .state,
            )
            assertEquals(listOf("Added by hand"), sourceGroups(pages.list()).map { it.title })
        }
}

class FolderNamesTest {
    @Test
    fun `a phones folder is called what the phone calls it and its address is not said`() =
        folders {
            val address = "content://com.android.externalstorage.documents/tree/primary%3ADocuments%2Fstatements"
            settings.addLocal(address, "statements")
            val folder = pages.list().folders.single()
            assertEquals("statements", folder.name)
            assertEquals("On this device  ·  0 files in use", page(folder.id).about)
        }

    @Test
    fun `a computers folder is called its last part`() =
        folders {
            val folder = addLocal("/home/someone/statements/")
            assertEquals("statements", page(folder).name)
            assertTrue(page(folder).about.startsWith("On this device, at /home/someone/statements/"))
        }
}

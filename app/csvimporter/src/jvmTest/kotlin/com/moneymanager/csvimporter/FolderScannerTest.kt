package com.moneymanager.csvimporter

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.database.writer.write
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.Device
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importengineapi.SourceChange
import com.moneymanager.importer.applyRequest
import com.moneymanager.importfilesource.ImportFileEntry
import com.moneymanager.importfilesource.ImportFileSource
import com.moneymanager.importfilesource.ImportSubfolder
import com.moneymanager.pdf.testing.minimalPdf
import com.moneymanager.tasks.Progress
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

class FolderScannerTest {
    @Test
    fun `a scanned PDF is told of as it is parsed and scanned and its share done only grows`() =
        runTest {
            withInMemoryLedger { database ->
                val fixture = Folders(database)
                val folder = fixture.addLocal("laptop")
                // A page with nothing on it, which is all ASCII, and is scanned as it holds no text.
                fixture.backend.files("laptop")["scan.pdf"] = minimalPdf().decodeToString()
                val said = mutableListOf<Progress>()

                fixture.local(folder) { said += it }

                val details = said.map { it.detail }
                assertTrue("0 of 1 files · laptop/scan.pdf: parsing" in details, "$details")
                assertTrue("0 of 1 files · laptop/scan.pdf: OCR scanning page 1 of 1" in details, "$details")
                val shares = said.mapNotNull { it.fraction }
                assertEquals(shares.sorted(), shares)
                assertEquals(1f, shares.last())
            }
        }

    @Test
    fun `a file that cannot be read is only listed until it or the strategies change`() =
        runTest {
            withInMemoryLedger { database ->
                val fixture = Folders(database)
                val folder = fixture.addLocal("laptop")
                val files = fixture.backend.files("laptop")
                files["odd.csv"] = "Foo,Bar\n1,2\n"

                val first = fixture.local(folder).problems.single()
                val again = fixture.local(folder).problems.single()
                files["odd.csv"] = "Foo,Bar\n3,4\n"
                val changed = fixture.local(folder).problems.single()

                assertTrue(first.waiting != null)
                assertEquals(first.reason, again.reason)
                assertEquals(null, again.waiting)
                assertTrue(changed.waiting != null)
                files.clear()
                fixture.local(folder)
                assertTrue(
                    database.read.importFoldersQueries
                        .notAdded(folder)
                        .awaitAsList()
                        .isEmpty(),
                )
            }
        }

    @Test
    fun `replacement by already known content removes only a source with no other place and can be refused`() =
        runTest {
            withInMemoryLedger { database ->
                val fixture = Folders(database)
                val local = fixture.addLocal("laptop")
                val drive = fixture.addDrive("drive")
                fixture.backend.files("laptop")["statement.csv"] = A
                fixture.backend.files("drive")["copy.csv"] = B
                fixture.local(local).preview().confirm()
                fixture.drive(drive).preview().confirm()

                val oldSource = fixture.source(local, "statement.csv")
                val known = fixture.source(drive, "copy.csv")
                val oldVersion = fixture.version(local, "statement.csv")
                fixture.backend.files("laptop")["statement.csv"] = B
                val replacement = fixture.local(local)
                val preview = replacement.preview()
                assertEquals(1, preview.report.transactionsRemoved.size)
                assertEquals(oldSource, fixture.source(local, "statement.csv"))
                assertEquals(oldVersion, fixture.version(local, "statement.csv"))
                assertFalse(
                    database.read.sourceLifecycleQueries
                        .isSourceRemoved(oldSource)
                        .awaitAsOne(),
                )
                val refused = fixture.local(local)
                assertEquals(preview.report, refused.preview().report)
                val kept = refused.preview(setOf(SourceKey(fileChecksum(A.encodeToByteArray()))))
                assertEquals(emptyList(), kept.report.transactionsRemoved)
                kept.confirm()
                assertEquals(known, fixture.source(local, "statement.csv"))
                assertFalse(
                    database.read.sourceLifecycleQueries
                        .isSourceRemoved(oldSource)
                        .awaitAsOne(),
                )
                assertFalse(
                    fixture
                        .local(local)
                        .preview()
                        .report.changed,
                )
            }
        }

    @Test
    fun `swapping two filenames preserves both sources and a replacement with no copy removes the old one`() =
        runTest {
            withInMemoryLedger { database ->
                val fixture = Folders(database)
                val folder = fixture.addLocal("laptop")
                val files = fixture.backend.files("laptop")
                files["a.csv"] = A
                files["b.csv"] = B
                assertEquals(
                    RequestStatus.SAVED,
                    fixture
                        .local(folder)
                        .preview()
                        .confirm()
                        .status,
                )
                val sourceA = fixture.source(folder, "a.csv")
                val sourceB = fixture.source(folder, "b.csv")
                files["a.csv"] = B
                files["b.csv"] = A
                val swap = fixture.local(folder).preview()
                assertEquals(emptyList(), swap.report.transactionsRemoved)
                swap.confirm()
                assertEquals(sourceB, fixture.source(folder, "a.csv"))
                assertEquals(sourceA, fixture.source(folder, "b.csv"))
                files["b.csv"] = B
                val replacement = fixture.local(folder).preview()
                assertEquals(1, replacement.report.transactionsRemoved.size)
                replacement.confirm()
                assertTrue(
                    database.read.sourceLifecycleQueries
                        .isSourceRemoved(sourceA)
                        .awaitAsOne(),
                )
            }
        }

    @Test
    fun `a source that still has a second location survives and an abandoned preview retries the same replacement`() =
        runTest {
            withInMemoryLedger { database ->
                val fixture = Folders(database)
                val local = fixture.addLocal("laptop")
                val drive = fixture.addDrive("drive")
                fixture.backend.files("laptop")["statement.csv"] = A
                fixture.backend.files("drive")["copy.csv"] = A
                fixture.backend.files("drive")["known.csv"] = B
                fixture.drive(drive).preview().confirm()
                fixture.local(local).preview().confirm()
                val old = fixture.source(local, "statement.csv")
                fixture.backend.files("laptop")["statement.csv"] = B
                val first = fixture.local(local).preview()
                assertEquals(emptyList(), first.report.transactionsRemoved)
                assertEquals(emptyList(), first.report.transactionsMade)
                assertEquals(old, fixture.source(local, "statement.csv"))
                val retry = fixture.local(local).preview()
                assertEquals(first.report, retry.report)
                retry.confirm()
                assertFalse(
                    database.read.sourceLifecycleQueries
                        .isSourceRemoved(old)
                        .awaitAsOne(),
                )
                assertEquals(old, fixture.source(drive, "copy.csv"))
                assertEquals(fixture.source(drive, "known.csv"), fixture.source(local, "statement.csv"))
            }
        }

    @Test
    fun `an erased file is not added again from its folder`() =
        runTest {
            withInMemoryLedger { database ->
                val fixture = Folders(database)
                val folder = fixture.addLocal("laptop")
                val files = fixture.backend.files("laptop")
                files["statement.csv"] = A
                fixture.local(folder).preview().confirm()
                val key = SourceKey(fileChecksum(A.encodeToByteArray()))
                val stamp = ChangeStamp(Instant.parse("2026-06-02T00:00:00Z"), LAPTOP)
                database.applyRequest(ImportRequest(time = stamp, sourceChanges = mapOf(key to SourceChange.REMOVE)))
                database.applyRequest(ImportRequest(time = stamp, sourceChanges = mapOf(key to SourceChange.ERASE)))

                val again = fixture.local(folder).preview().report
                assertFalse(again.changed)
                assertEquals(emptySet(), fixture.local(folder).found)
                files["renamed.csv"] = A
                assertEquals(emptySet(), fixture.local(folder).found)

                files["statement.csv"] = B
                assertEquals(
                    1,
                    fixture
                        .local(folder)
                        .preview()
                        .report.transactionsMade.size,
                )
            }
        }

    private class Folders(
        private val database: LedgerDatabase,
    ) {
        val backend = MemoryFolders()
        private val scanner = FolderScanner(database, backend::open, backend::open, LAPTOP) { Instant.parse("2026-06-01T00:00:00Z") }
        private val strategy =
            csvStrategy(
                listOf("Date", "Amount"),
                """[{"then":{"time":{"read":"{Date}","formats":["yyyy-MM-dd"]},$PAYMENT}}]""",
            )

        suspend fun addLocal(ref: String): Long {
            database.write.importFoldersQueries.registerDevice(LAPTOP.installation, LAPTOP.name)
            val device =
                database.read.importFoldersQueries
                    .deviceByInstallation(LAPTOP.installation)
                    .awaitAsOne()
                    .id
            database.write.importFoldersQueries.insertFolder(ref)
            val folder =
                database.read.ledgerQueries
                    .lastId()
                    .awaitAsOne()
            database.write.importFoldersQueries.saveLocalFolder(folder, device, ref)
            return folder
        }

        suspend fun addDrive(ref: String): Long {
            database.write.importFoldersQueries.insertFolder(ref)
            val folder =
                database.read.ledgerQueries
                    .lastId()
                    .awaitAsOne()
            database.write.importFoldersQueries.saveDriveFolder(folder, ref)
            return folder
        }

        suspend fun local(
            folder: Long,
            progress: (Progress) -> Unit = {},
        ): FolderScan = scanner.scanLocal(folder, listOf(strategy), progress = progress)

        suspend fun drive(folder: Long): FolderScan = scanner.scanDrive(folder, listOf(strategy))

        suspend fun version(
            folder: Long,
            key: String,
        ): String =
            database.read.importFoldersQueries
                .folderFile(folder, key)
                .awaitAsOne()
                .version

        suspend fun source(
            folder: Long,
            key: String,
        ): Long {
            val known =
                database.read.importFoldersQueries
                    .folderFile(folder, key)
                    .awaitAsOne()
            return database.read.importFoldersQueries
                .folderFileSource(known.id)
                .awaitAsOne()
        }
    }

    private class MemoryFolders {
        private val contents = mutableMapOf<String, MutableMap<String, String>>()

        fun files(folder: String): MutableMap<String, String> = contents.getOrPut(folder) { mutableMapOf() }

        fun open(ref: String): ImportFileSource {
            val files = files(ref)
            return object : ImportFileSource {
                override suspend fun list(): List<ImportFileEntry> = files.keys.sorted().map { ImportFileEntry(it, it, null) }

                override suspend fun listSubfolders(): List<ImportSubfolder> = emptyList()

                override suspend fun download(fileRef: String): ByteArray = files.getValue(fileRef).encodeToByteArray()
            }
        }
    }

    private companion object {
        const val A = "Date,Amount\n2026-05-01,-5\n"
        const val B = "Date,Amount\n2026-05-02,-9\n"
    }
}

private val LAPTOP = Device("1".repeat(32), "Laptop")

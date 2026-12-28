package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.writer.write
import com.moneymanager.importer.removeImportStrategy
import com.moneymanager.importer.saveImportStrategy
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FolderStorageTest {
    @Test
    fun `devices and folder places are distinct but the saved content is shared`() =
        runTest {
            withCheckedInMemoryLedger { database ->
                val ledgerReads = database.read.ledgerQueries
                val ledgerWrites = database.write.ledgerQueries
                val foldersReads = database.read.importFoldersQueries
                val testFoldersReads = database.testReads.sourceReadsQueries
                val foldersWrites = database.write.importFoldersQueries
                val strategiesReads = database.read.strategiesQueries
                val testStrategiesReads = database.testReads.sourceReadsQueries
                val strategiesWrites = database.write.strategiesQueries
                val one = "1".repeat(32)
                val two = "2".repeat(32)
                foldersWrites.registerDevice(one, "Laptop")
                val first = foldersReads.deviceByInstallation(one).awaitAsOne().id
                foldersWrites.registerDevice(two, "Laptop")
                val second = foldersReads.deviceByInstallation(two).awaitAsOne().id
                assertNotEquals(first, second)
                foldersWrites.registerDevice(one, "Renamed laptop")
                assertEquals(first, foldersReads.deviceByInstallation(one).awaitAsOne().id)
                foldersWrites.insertFolder("Imports")
                val local = ledgerReads.lastId().awaitAsOne()
                foldersWrites.saveLocalFolder(local, first, "/home/imports")
                foldersWrites.insertFolder("Cloud")
                val drive = ledgerReads.lastId().awaitAsOne()
                foldersWrites.saveDriveFolder(drive, "drive-id")
                assertFails { foldersWrites.saveLocalFolder(drive, second, "/home/cloud") }
                assertEquals(local, foldersReads.localFoldersForDevice(one).awaitAsOne().id)
                assertTrue(foldersReads.localFoldersForDevice(two).awaitAsList().isEmpty())
                foldersWrites.skipFolderPath(local, "old")
                foldersWrites.setFolderUnasked(local)
                assertEquals("old", foldersReads.skippedFolderPaths(local).awaitAsOne())
                assertTrue(testFoldersReads.folderUnasked(local).awaitAsOne())
                assertTrue(database.isSkippedFolderPath(local, "old/2025/statement.csv"))
                val entities = database.write.entitiesQueries
                entities.insertEntity("ACCOUNT", "Savings")
                val savings = ledgerReads.lastId().awaitAsOne()
                entities.insertAccount(savings)
                entities.insertEntity("ACCOUNT", "Joint")
                val joint = ledgerReads.lastId().awaitAsOne()
                entities.insertAccount(joint)
                foldersWrites.setFolderAccount(local, "", savings)
                foldersWrites.setFolderAccount(local, "joint", joint)
                assertEquals(joint, database.folderAccountForPath(local, "joint/2026/statement.csv"))
                assertEquals(savings, database.folderAccountForPath(local, "jointly/statement.csv"))

                ledgerWrites.insertSource("2026-12-01T00:00:00Z")
                val source = ledgerReads.lastId().awaitAsOne()
                ledgerWrites.insertFile(source, "statement.csv", "checksum")
                database.write.filesQueries.insertBlob(source, byteArrayOf(1))
                foldersWrites.rememberFolderFile(local, "statement.csv", "statement.csv", "v1")
                val localFile = foldersReads.folderFile(local, "statement.csv").awaitAsOne().id
                foldersWrites.linkFolderFile(localFile, source)
                foldersWrites.rememberFolderFile(drive, "drive-file", "statement.csv", "checksum")
                val driveFile = foldersReads.folderFile(drive, "drive-file").awaitAsOne().id
                foldersWrites.linkFolderFile(driveFile, source)
                assertEquals(2, foldersReads.placesForSource(source).awaitAsList().size)
                foldersWrites.removeFolder(local)
                assertEquals(driveFile, foldersReads.placesForSource(source).awaitAsOne().id)
                assertEquals(
                    source,
                    database.read.filesQueries
                        .fileByChecksum("checksum")
                        .awaitAsOne(),
                )

                val before = ledgerReads.mark().awaitAsOne()
                val strategy = database.saveImportStrategy("Bank CSV", """{"rules":[]}""")
                assertNotEquals(before, ledgerReads.mark().awaitAsOne())
                ledgerWrites.insertChange("2026-12-01T00:00:00Z", first)
                val change = ledgerReads.lastId().awaitAsOne()
                ledgerWrites.linkChange(change, source, "ADDED")
                strategiesWrites.recordReading(change, source, strategy)
                database.write.entitiesQueries.setSourceStrategy(source, "Bank CSV")
                strategiesWrites.recordReadingWindow(change, source, 3)
                assertEquals(first, testFoldersReads.deviceForChange(change).awaitAsOne().id)
                assertEquals(3L, testStrategiesReads.readingsForSource(source).awaitAsOne().business_days)
                assertTrue(database.removeImportStrategy("Bank CSV"))
                assertTrue(strategiesReads.availableStrategies().awaitAsList().isEmpty())
                assertEquals(source, strategiesReads.sourcesReadWithStrategy("bank csv").awaitAsOne())
                assertEquals(strategy, database.saveImportStrategy("bank csv", """{"rules":[1]}"""))
                assertEquals(strategy, strategiesReads.availableStrategies().awaitAsOne().id)

                val unused = database.saveImportStrategy("Unused", "{}")
                assertTrue(database.removeImportStrategy("Unused"))
                assertNull(strategiesReads.strategyByName("Unused").awaitAsOneOrNull())
                assertNotEquals(strategy, unused)
                strategiesWrites.saveConnection(strategy, "Bank login")
                val connection = strategiesReads.connectionByName("Bank login").awaitAsOne().id
                ledgerWrites.insertSource("2026-12-02T00:00:00Z")
                val download = ledgerReads.lastId().awaitAsOne()
                database.write.downloadsQueries.insertDownload(download)
                strategiesWrites.linkDownloadConnection(download, connection)
                assertEquals(download, strategiesReads.downloadsForConnection(connection).awaitAsOne())
                assertNoProblems(database.integrityProblems())
            }
        }
}

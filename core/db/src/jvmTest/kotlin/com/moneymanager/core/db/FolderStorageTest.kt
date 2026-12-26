package com.moneymanager.core.db

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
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
                val ledger = database.ledgerQueries
                val folders = database.importFoldersQueries
                val strategies = database.strategiesQueries
                val one = "1".repeat(32)
                val two = "2".repeat(32)
                folders.registerDevice(one, "Laptop")
                val first = folders.deviceByInstallation(one).awaitAsOne().id
                folders.registerDevice(two, "Laptop")
                val second = folders.deviceByInstallation(two).awaitAsOne().id
                assertNotEquals(first, second)
                folders.registerDevice(one, "Renamed laptop")
                assertEquals(first, folders.deviceByInstallation(one).awaitAsOne().id)
                folders.insertFolder("Imports")
                val local = ledger.lastId().awaitAsOne()
                folders.saveLocalFolder(local, first, "/home/imports")
                folders.insertFolder("Cloud")
                val drive = ledger.lastId().awaitAsOne()
                folders.saveDriveFolder(drive, "drive-id")
                assertFails { folders.saveLocalFolder(drive, second, "/home/cloud") }
                assertEquals(local, folders.localFoldersForDevice(first).awaitAsOne().id)
                assertTrue(folders.localFoldersForDevice(second).awaitAsList().isEmpty())
                folders.skipFolderPath(local, "old")
                folders.setFolderUnasked(local)
                assertEquals("old", folders.skippedFolderPaths(local).awaitAsOne())
                assertTrue(folders.folderUnasked(local).awaitAsOne())
                assertTrue(database.isSkippedFolderPath(local, "old/2025/statement.csv"))
                val entities = database.entitiesQueries
                entities.insertEntity("ACCOUNT", "Savings")
                val savings = ledger.lastId().awaitAsOne()
                entities.insertAccount(savings)
                entities.insertEntity("ACCOUNT", "Joint")
                val joint = ledger.lastId().awaitAsOne()
                entities.insertAccount(joint)
                folders.setFolderAccount(local, "", savings)
                folders.setFolderAccount(local, "joint", joint)
                assertEquals(joint, database.folderAccountForPath(local, "joint/2026/statement.csv"))
                assertEquals(savings, database.folderAccountForPath(local, "jointly/statement.csv"))

                ledger.insertSource("2026-12-01T00:00:00Z")
                val source = ledger.lastId().awaitAsOne()
                ledger.insertFile(source, "statement.csv", "checksum")
                database.filesQueries.insertBlob(source, byteArrayOf(1))
                folders.rememberFolderFile(local, "statement.csv", "statement.csv", "v1")
                val localFile = folders.folderFile(local, "statement.csv").awaitAsOne().id
                folders.linkFolderFile(localFile, source)
                folders.rememberFolderFile(drive, "drive-file", "statement.csv", "checksum")
                val driveFile = folders.folderFile(drive, "drive-file").awaitAsOne().id
                folders.linkFolderFile(driveFile, source)
                assertEquals(2, folders.placesForSource(source).awaitAsList().size)
                folders.removeFolder(local)
                assertEquals(driveFile, folders.placesForSource(source).awaitAsOne().id)
                assertEquals(source, database.filesQueries.fileByChecksum("checksum").awaitAsOne())

                val before = ledger.mark().awaitAsOne()
                val strategy = database.saveImportStrategy("Bank CSV", """{"rules":[]}""")
                assertNotEquals(before, ledger.mark().awaitAsOne())
                ledger.insertChange("2026-12-01T00:00:00Z")
                val change = ledger.lastId().awaitAsOne()
                folders.linkChangeDevice(change, first)
                ledger.linkChange(change, source)
                strategies.recordReading(change, source, strategy)
                database.entitiesQueries.setSourceStrategy(source, "Bank CSV")
                strategies.recordReadingWindow(change, source, 3)
                assertEquals(first, folders.deviceForChange(change).awaitAsOne().id)
                assertEquals(3L, strategies.readingsForSource(source).awaitAsOne().business_days)
                assertTrue(database.removeImportStrategy("Bank CSV"))
                assertTrue(strategies.availableStrategies().awaitAsList().isEmpty())
                assertEquals(source, strategies.sourcesReadWithStrategy("bank csv").awaitAsOne())
                assertEquals(strategy, database.saveImportStrategy("bank csv", """{"rules":[1]}"""))
                assertEquals(strategy, strategies.availableStrategies().awaitAsOne().id)

                val unused = database.saveImportStrategy("Unused", "{}")
                assertTrue(database.removeImportStrategy("Unused"))
                assertNull(strategies.strategyByName("Unused").awaitAsOneOrNull())
                assertNotEquals(strategy, unused)
                strategies.saveConnection(strategy, "Bank login")
                val connection = strategies.connectionByName("Bank login").awaitAsOne().id
                ledger.insertSource("2026-12-02T00:00:00Z")
                val download = ledger.lastId().awaitAsOne()
                database.downloadsQueries.insertDownload(download)
                strategies.linkDownloadConnection(download, connection)
                assertEquals(download, strategies.downloadsForConnection(connection).awaitAsOne())
                assertNoProblems(database.integrityProblems())
            }
        }
}

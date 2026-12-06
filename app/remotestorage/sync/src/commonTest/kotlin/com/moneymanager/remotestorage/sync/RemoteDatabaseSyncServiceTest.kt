package com.moneymanager.remotestorage.sync

import com.moneymanager.archive.ArchiveCodec
import com.moneymanager.archive.ArchiveDecryptionException
import com.moneymanager.localsettings.KEY_ARCHIVE_COMPRESSION_LEVEL
import com.moneymanager.remotestorage.testing.InMemoryStorageProvider
import com.moneymanager.test.database.createTestDatabaseLocation
import com.moneymanager.test.database.createTestDatabaseManager
import com.moneymanager.test.database.deleteTestDatabase
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class RemoteDatabaseSyncServiceTest {
    @Test
    fun createRemoteThenHydrateRoundTripsTheDatabase() =
        runTest {
            val manager = createTestDatabaseManager()
            val sourceLocation = createTestDatabaseLocation()
            val cacheLocation = createTestDatabaseLocation()
            val targetLocation = createTestDatabaseLocation()
            try {
                val database = manager.openDatabase(sourceLocation)
                // A freshly created database is seeded with default currencies.
                val originalCurrencies = database.countCurrencies()
                assertTrue(originalCurrencies > 0, "seeded database should have currencies")

                val provider = InMemoryStorageProvider()
                val sync = RemoteDatabaseSyncService(manager, InMemoryLocalSettings())

                val binding = sync.createRemote(provider, "test.mmdb", cacheLocation, database, "pw")
                assertEquals(binding, sync.activeBinding(), "binding should be persisted")
                assertEquals(1, provider.list().size, "archive should be uploaded")
                assertEquals(
                    provider.stat(binding.remoteFileId)?.revisionId,
                    binding.syncedRevision,
                    "createRemote should record the uploaded revision as the synced baseline",
                )

                val hydrated = sync.hydrate(provider, binding.copy(localCachePath = targetLocation.toString()), "pw")
                assertEquals(
                    provider.stat(binding.remoteFileId)?.revisionId,
                    hydrated.revisionId,
                    "hydrate should report the downloaded revision",
                )
                val restored = manager.openDatabase(hydrated.location)
                try {
                    assertEquals(originalCurrencies, restored.countCurrencies(), "data should survive the round trip")
                } finally {
                    restored.close()
                }
                database.close()
            } finally {
                deleteTestDatabase(sourceLocation)
                deleteTestDatabase(cacheLocation)
                deleteTestDatabase(targetLocation)
            }
        }

    @Test
    fun hydrateWithWrongPasswordFails() =
        runTest {
            val manager = createTestDatabaseManager()
            val sourceLocation = createTestDatabaseLocation()
            val cacheLocation = createTestDatabaseLocation()
            val targetLocation = createTestDatabaseLocation()
            try {
                val database = manager.openDatabase(sourceLocation)
                val provider = InMemoryStorageProvider()
                val sync = RemoteDatabaseSyncService(manager, InMemoryLocalSettings())
                val binding = sync.createRemote(provider, "test.mmdb", cacheLocation, database, "correct")

                assertFailsWith<ArchiveDecryptionException> {
                    sync.hydrate(provider, binding.copy(localCachePath = targetLocation.toString()), "wrong")
                }
                database.close()
            } finally {
                deleteTestDatabase(sourceLocation)
                deleteTestDatabase(cacheLocation)
                deleteTestDatabase(targetLocation)
            }
        }

    @Test
    fun compressionLevelDefaultsToTheFastestAndPersistsInTheSettings() =
        runTest {
            val settings = InMemoryLocalSettings()
            val sync = RemoteDatabaseSyncService(createTestDatabaseManager(), settings)
            assertEquals(ArchiveCodec.DEFAULT_COMPRESSION_LEVEL, sync.compressionLevel)

            sync.compressionLevel = 6

            assertEquals(6, sync.compressionLevel)
            // A second service over the same settings (the next run) sees the choice.
            assertEquals(6, RemoteDatabaseSyncService(createTestDatabaseManager(), settings).compressionLevel)
        }

    @Test
    fun compressionLevelIsClampedAndAGarbledSettingFallsBackToTheDefault() =
        runTest {
            val settings = InMemoryLocalSettings()
            val sync = RemoteDatabaseSyncService(createTestDatabaseManager(), settings)

            sync.compressionLevel = 99
            assertEquals(ArchiveCodec.MAX_COMPRESSION_LEVEL, sync.compressionLevel)
            sync.compressionLevel = -3
            assertEquals(ArchiveCodec.MIN_COMPRESSION_LEVEL, sync.compressionLevel)

            settings.putString(KEY_ARCHIVE_COMPRESSION_LEVEL, "fast")
            assertEquals(ArchiveCodec.DEFAULT_COMPRESSION_LEVEL, sync.compressionLevel)
            settings.putString(KEY_ARCHIVE_COMPRESSION_LEVEL, "42")
            assertEquals(ArchiveCodec.MAX_COMPRESSION_LEVEL, sync.compressionLevel)
        }

    @Test
    fun uploadsAreCompressedAtTheChosenLevelAndStillHydrate() =
        runTest {
            val manager = createTestDatabaseManager()
            val sourceLocation = createTestDatabaseLocation()
            val cacheLocation = createTestDatabaseLocation()
            try {
                val database = manager.openDatabase(sourceLocation)
                val currencies = database.countCurrencies()
                val provider = InMemoryStorageProvider()
                val sync = RemoteDatabaseSyncService(manager, InMemoryLocalSettings())
                sync.compressionLevel = ArchiveCodec.MAX_COMPRESSION_LEVEL

                val binding = sync.createRemote(provider, "level9.mmdb", cacheLocation, database, "pw")
                database.close()

                val hydrated = sync.hydrate(provider, binding, "pw")
                val reopened = manager.openDatabase(hydrated.location)
                assertEquals(currencies, reopened.countCurrencies())
                reopened.close()
            } finally {
                deleteTestDatabase(sourceLocation)
                deleteTestDatabase(cacheLocation)
            }
        }
}

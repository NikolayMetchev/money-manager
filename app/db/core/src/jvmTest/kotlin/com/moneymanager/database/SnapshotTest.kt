package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.moneymanager.test.database.insertTestChange
import kotlinx.coroutines.test.runTest
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class SnapshotTest {
    @Test
    fun `a compact backup keeps the mark and a settings edit renews it`() =
        runTest {
            val name = Random.nextLong().toULong().toString()
            val live = Path(SystemTemporaryDirectory, "mm-live-$name.db")
            val backup = Path(SystemTemporaryDirectory, "mm-backup-$name.db")
            val content = byteArrayOf(11, 22, 33)
            try {
                val saved =
                    withCheckedFileLedger(live) { database ->
                        database.transaction {
                            val ledger = database.ledgerQueries
                            ledger.insertSource("2026-12-01T00:00:00Z")
                            val source = ledger.lastId().awaitAsOne()
                            ledger.insertFile(source, "statement.csv", "retained")
                            database.filesQueries.insertBlob(source, content)
                            ledger.insertSource("2026-12-02T00:00:00Z")
                            val removed = ledger.lastId().awaitAsOne()
                            ledger.insertFile(removed, "large.csv", "removed")
                            database.filesQueries.insertBlob(removed, ByteArray(1024 * 1024))
                            val change = database.insertTestChange("2026-12-03T00:00:00Z")
                            database.eraseSourceWithHistory(removed, change)
                        }
                        val before = database.ledgerQueries.mark().awaitAsOne()
                        database.completeSetup()
                        val after = database.ledgerQueries.mark().awaitAsOne()
                        assertNotEquals(before, after)
                        database.completeSetup()
                        assertEquals(after, database.ledgerQueries.mark().awaitAsOne())
                        snapshotLedger(live, backup)
                        assertFails { snapshotLedger(live, backup) }
                        assertEquals(after, database.ledgerQueries.mark().awaitAsOne())
                        assertNoProblems(database.integrityProblems())
                        after
                    }
                assertTrue(
                    requireNotNull(SystemFileSystem.metadataOrNull(backup)).size <
                        requireNotNull(SystemFileSystem.metadataOrNull(live)).size,
                )
                JdbcSqliteDriver("jdbc:sqlite:$live").use { driver ->
                    compactLedger(driver)
                }
                withCheckedFileLedger(live) { database ->
                    assertEquals(saved, database.ledgerQueries.mark().awaitAsOne())
                    val source = database.filesQueries.fileByChecksum("retained").awaitAsOne()
                    assertContentEquals(content, database.filesQueries.originalFile(source).awaitAsOne())
                }
                withCheckedFileLedger(backup) { database ->
                    assertTrue(database.settingsQueries.setupWizardCompleted().awaitAsOne())
                    assertEquals(saved, database.ledgerQueries.mark().awaitAsOne())
                    val source = database.filesQueries.fileByChecksum("retained").awaitAsOne()
                    assertContentEquals(content, database.filesQueries.originalFile(source).awaitAsOne())
                    assertNoProblems(database.integrityProblems())
                }
            } finally {
                SystemFileSystem.delete(backup, mustExist = false)
                SystemFileSystem.delete(live, mustExist = false)
            }
        }
}

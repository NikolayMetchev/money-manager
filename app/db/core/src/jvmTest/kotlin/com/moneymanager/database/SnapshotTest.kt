package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.moneymanager.database.writer.write
import com.moneymanager.importer.completeSetup
import com.moneymanager.importer.eraseSourceWithHistory
import com.moneymanager.test.database.insertTestChange
import kotlinx.coroutines.test.runTest
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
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
                            val ledgerReads = database.read.ledgerQueries
                            val ledgerWrites = database.write.ledgerQueries
                            ledgerWrites.insertSource("2026-12-01T00:00:00Z")
                            val source = ledgerReads.lastId().awaitAsOne()
                            ledgerWrites.insertFile(source, "statement.csv", "retained")
                            database.write.filesQueries.insertBlob(source, content)
                            ledgerWrites.insertSource("2026-12-02T00:00:00Z")
                            val removed = ledgerReads.lastId().awaitAsOne()
                            ledgerWrites.insertFile(removed, "large.csv", "removed")
                            database.write.filesQueries.insertBlob(removed, ByteArray(1024 * 1024))
                            val change = database.insertTestChange("2026-12-03T00:00:00Z")
                            database.eraseSourceWithHistory(removed, change)
                        }
                        val before =
                            database.read.ledgerQueries
                                .mark()
                                .awaitAsOne()
                        database.completeSetup()
                        val after =
                            database.read.ledgerQueries
                                .mark()
                                .awaitAsOne()
                        assertNotEquals(before, after)
                        database.completeSetup()
                        assertEquals(
                            after,
                            database.read.ledgerQueries
                                .mark()
                                .awaitAsOne(),
                        )
                        JdbcSqliteDriver("jdbc:sqlite:$live").use { compactLedger(it, backup.toString()) }
                        assertEquals(
                            after,
                            database.read.ledgerQueries
                                .mark()
                                .awaitAsOne(),
                        )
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
                    assertEquals(
                        saved,
                        database.read.ledgerQueries
                            .mark()
                            .awaitAsOne(),
                    )
                    val source =
                        database.read.filesQueries
                            .fileByChecksum("retained")
                            .awaitAsOne()
                    assertContentEquals(
                        content,
                        database.read.filesQueries
                            .originalFile(source)
                            .awaitAsOne(),
                    )
                }
                withCheckedFileLedger(backup) { database ->
                    assertTrue(
                        database.read.settingsQueries
                            .setupWizardCompleted()
                            .awaitAsOne(),
                    )
                    assertEquals(
                        saved,
                        database.read.ledgerQueries
                            .mark()
                            .awaitAsOne(),
                    )
                    val source =
                        database.read.filesQueries
                            .fileByChecksum("retained")
                            .awaitAsOne()
                    assertContentEquals(
                        content,
                        database.read.filesQueries
                            .originalFile(source)
                            .awaitAsOne(),
                    )
                    assertNoProblems(database.integrityProblems())
                }
            } finally {
                SystemFileSystem.delete(backup, mustExist = false)
                SystemFileSystem.delete(live, mustExist = false)
            }
        }
}

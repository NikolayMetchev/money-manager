package com.moneymanager.core.db

import app.cash.sqldelight.async.coroutines.awaitAsOne
import kotlinx.coroutines.test.runTest
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.random.Random
import kotlin.test.Test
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
            try {
                val saved =
                    withFileLedger(live) { database ->
                        val before = database.ledgerQueries.mark().awaitAsOne()
                        database.completeSetup()
                        val after = database.ledgerQueries.mark().awaitAsOne()
                        assertNotEquals(before, after)
                        database.completeSetup()
                        assertEquals(after, database.ledgerQueries.mark().awaitAsOne())
                        snapshotLedger(live, backup)
                        after
                    }
                withFileLedger(backup) { database ->
                    assertTrue(database.settingsQueries.setupWizardCompleted().awaitAsOne())
                    assertEquals(saved, database.ledgerQueries.mark().awaitAsOne())
                }
            } finally {
                SystemFileSystem.delete(backup, mustExist = false)
                SystemFileSystem.delete(live, mustExist = false)
            }
        }
}

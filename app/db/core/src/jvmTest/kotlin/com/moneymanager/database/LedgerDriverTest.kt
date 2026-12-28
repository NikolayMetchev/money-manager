package com.moneymanager.database

import app.cash.sqldelight.TransacterImpl
import app.cash.sqldelight.db.QueryResult
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import java.sql.DriverManager
import java.util.Properties
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails

class LedgerDriverTest {
    @Test
    fun `a transaction that could not commit leaves the connection fit for the next`() {
        val file = Path(SystemTemporaryDirectory, "mm-driver-${Random.nextLong()}.db")
        val url = "jdbc:sqlite:$file"
        try {
            val properties = Properties().apply { setProperty("busy_timeout", "50") }
            LedgerDriver(url, properties).use { driver ->
                val transacter = object : TransacterImpl(driver) {}
                driver.execute(null, "CREATE TABLE entry (id INTEGER PRIMARY KEY)", 0)
                DriverManager.getConnection(url).use { reader ->
                    reader.autoCommit = false
                    reader.createStatement().use { it.executeQuery("SELECT * FROM entry").close() }
                    // The reader's lock stops the commit, so the transaction fails at its end.
                    assertFails { transacter.transaction { driver.execute(1, "INSERT INTO entry DEFAULT VALUES", 0) } }
                    reader.rollback()
                }
                transacter.transaction { driver.execute(1, "INSERT INTO entry DEFAULT VALUES", 0) }
                val count =
                    driver
                        .executeQuery(2, "SELECT count(*) FROM entry", { cursor ->
                            cursor.next()
                            QueryResult.Value(checkNotNull(cursor.getLong(0)))
                        }, 0)
                        .value
                assertEquals(1L, count)
            }
        } finally {
            SystemFileSystem.delete(file, mustExist = false)
        }
    }

    @Test
    fun `the ledger is read while another connection is writing it`() {
        val file = Path(SystemTemporaryDirectory, "mm-driver-${Random.nextLong()}.db")
        val url = "jdbc:sqlite:$file"
        try {
            LedgerDriver(url, ledgerProperties()).use { driver ->
                driver.execute(null, "CREATE TABLE entry (id INTEGER PRIMARY KEY)", 0)
                DriverManager.getConnection(url).use { writer ->
                    writer.createStatement().use {
                        it.execute("BEGIN EXCLUSIVE")
                        it.execute("INSERT INTO entry DEFAULT VALUES")
                        val count =
                            driver
                                .executeQuery(1, "SELECT count(*) FROM entry", { cursor ->
                                    cursor.next()
                                    QueryResult.Value(checkNotNull(cursor.getLong(0)))
                                }, 0)
                                .value
                        assertEquals(0L, count)
                        it.execute("COMMIT")
                    }
                }
            }
        } finally {
            listOf("", "-wal", "-shm").forEach { SystemFileSystem.delete(Path("$file$it"), mustExist = false) }
        }
    }
}

package com.moneymanager.database

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.test.runTest
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlinx.io.readByteArray
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

private const val VERSION_1 =
    "This is a Money Manager 1 database, which can't be converted. Make a new one and add your files again. " +
        "Money Manager 1 still opens this one."

class LedgerFormatTest {
    @Test
    fun `opening a version one ledger reports the version and preserves the file`() =
        runTest {
            val path = Path(SystemTemporaryDirectory, "mm-old-${Random.nextLong().toULong()}.db")
            try {
                JdbcSqliteDriver("jdbc:sqlite:$path").use { driver ->
                    driver.execute(null, "CREATE TABLE account (id INTEGER PRIMARY KEY)", 0)
                    driver.execute(null, "CREATE TABLE transfer (id INTEGER PRIMARY KEY)", 0)
                }
                val before = SystemFileSystem.source(path).buffered().use { it.readByteArray() }
                val failure = assertFailsWith<LedgerOpenException> { withFileLedger(path) { } }
                assertEquals(
                    VERSION_1,
                    failure.message,
                )
                val after = SystemFileSystem.source(path).buffered().use { it.readByteArray() }
                assertContentEquals(before, after)
            } finally {
                SystemFileSystem.delete(path, mustExist = false)
            }
        }

    @Test
    fun `a database is found again whatever characters its path has`() =
        runTest {
            val path = Path(SystemTemporaryDirectory, "mm ~#?%-${Random.nextLong().toULong()}.db")
            try {
                withFileLedger(path) { }

                // The second time it is there already, so its format is read through a URI made of the path.
                withFileLedger(path) { }
            } finally {
                SystemFileSystem.delete(path, mustExist = false)
            }
        }
}

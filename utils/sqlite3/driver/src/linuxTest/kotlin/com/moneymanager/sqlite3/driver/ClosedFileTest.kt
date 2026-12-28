@file:OptIn(ExperimentalForeignApi::class)

package com.moneymanager.sqlite3.driver

import app.cash.sqldelight.db.QueryResult
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.readBytes
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import platform.posix.readlink
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertTrue

/** On Linux alone, where a program can see which files it has open. Windows refuses to delete an open one. */
class ClosedFileTest {
    @Test
    fun a_query_that_fails_as_it_runs_leaves_no_file_open_after_closing() {
        val file = Path(SystemTemporaryDirectory, "closed-${Random.nextLong().toULong()}.db")
        val driver = fileSqliteDriver(file, busyTimeoutMillis = 1000, writeAheadLog = false)
        try {
            driver.execute(null, "CREATE TABLE thing (id INTEGER PRIMARY KEY)", 0)
            assertFails {
                driver.executeQuery(null, "SELECT abs(-9223372036854775808)", { QueryResult.Value(it.next().value) }, 0)
            }
            assertTrue(timesOpen(file.name) > 0, "The test can't see the open database")

            driver.close()

            assertEquals(0, timesOpen(file.name))
        } finally {
            SystemFileSystem.delete(file, mustExist = false)
        }
    }

    private fun timesOpen(name: String): Int = SystemFileSystem.list(Path("/proc/self/fd")).count { name in target(it.toString()) }

    private fun target(link: String): String =
        memScoped {
            val buffer = allocArray<ByteVar>(PATH_BYTES)
            val length = readlink(link, buffer, PATH_BYTES.convert())
            if (length < 0) "" else buffer.readBytes(length.toInt()).decodeToString()
        }

    private companion object {
        const val PATH_BYTES = 4096
    }
}

package com.moneymanager.core.strategy

import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.test.runTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PlatformSqliteDeviceTest {
    @Test
    fun readsAnOriginalDatabaseAndRunsProjectionFunctions() =
        runTest {
            val file = File.createTempFile("sqlite-test-", ".db")
            try {
                SQLiteDatabase.openOrCreateDatabase(file, null).use { database ->
                    database.execSQL("CREATE TABLE entries (id TEXT, units TEXT)")
                    database.execSQL("INSERT INTO entries VALUES (?, ?)", arrayOf("wallet", "1000000000000000001"))
                }
                checkNotNull(platformSqliteFiles()).open(file.readBytes()) { database ->
                    assertContains(database.tables(), "entries")
                    assertEquals(
                        listOf(listOf("1.000000000000000001", null)),
                        database.query("SELECT decimal_ratio(units,1000000000000000000), decimal_ratio(NULL,1) FROM entries").rows,
                    )
                    assertFailsWith<IllegalArgumentException> { database.query("SELECT 1; DELETE FROM entries") }
                    assertFailsWith<IllegalArgumentException> { database.query("WITH a AS (SELECT 1) DELETE FROM entries") }
                    assertEquals(1, database.rows("entries").rows.size)
                }
            } finally {
                file.delete()
            }
        }
}

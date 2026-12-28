package com.moneymanager.tools.sampledb

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.integrityProblems
import com.moneymanager.database.withFileLedger
import kotlinx.coroutines.runBlocking
import kotlinx.io.files.Path
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SampleDbToolTest {
    private val dir = createTempDirectory("sample-db").toFile()

    @AfterTest
    fun cleanUp() {
        dir.deleteRecursively()
    }

    @Test
    fun `writes the people and accounts and transactions over a stale file`() {
        val db = File(dir, "sample.db")
        db.writeText("a stale file the tool replaces")
        main(arrayOf("--payments=600", db.path))

        read(db) { database ->
            assertEquals(
                3,
                database.read.entitiesQueries
                    .entitiesOfKind("PERSON")
                    .awaitAsList()
                    .size,
            )
            assertTrue(
                database.read.entitiesQueries
                    .entitiesOfKind("ACCOUNT")
                    .awaitAsList()
                    .size > 30,
            )
            // Most everyday payments leave one account, so its first page is a real query.
            val busiest =
                database.read.reportQueries
                    .reportLegs()
                    .awaitAsList()
                    .count { it.account == "Monzo" }
            assertTrue(busiest > 600, "$busiest legs on Monzo")
            assertEquals(emptyList(), database.integrityProblems())
        }
    }

    @Test
    fun `an empty database has no accounts`() {
        val db = File(dir, "empty.db")
        main(arrayOf("--empty", db.path))

        read(db) { database ->
            assertEquals(
                emptyList(),
                database.read.entitiesQueries
                    .entitiesOfKind("ACCOUNT")
                    .awaitAsList(),
            )
            assertEquals(emptyList(), database.integrityProblems())
        }
    }

    private fun read(
        db: File,
        block: suspend (LedgerDatabase) -> Unit,
    ) = runBlocking { withFileLedger(Path(db.path), block) }
}

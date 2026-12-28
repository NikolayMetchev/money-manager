package com.moneymanager.query

import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importer.createEntity
import com.moneymanager.test.database.onTestDevice
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

private val AT = Instant.parse("2026-12-01T00:00:00Z")

/** What the list of sources calls what has no file or connection to take a name from. */
class SourceNamesTest {
    @Test
    fun `what was typed with no payment is called by what it is about`() =
        runTest {
            withInMemoryLedger { database ->
                database.createEntity(EntityKind.PERSON, "Alex", AT.onTestDevice())
                database.createEntity(EntityKind.ACCOUNT, "Current", AT.onTestDevice())

                val sources = SourceQueries(database).listing().sources

                assertEquals(listOf("Alex", "Current"), sources.map { it.name }.sorted())
            }
        }
}

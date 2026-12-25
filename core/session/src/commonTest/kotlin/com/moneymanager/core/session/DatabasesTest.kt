package com.moneymanager.core.session

import app.cash.sqldelight.Query
import app.cash.sqldelight.Transacter
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import com.moneymanager.core.db.Ledger
import com.moneymanager.core.db.LedgerOpenException
import com.moneymanager.core.db.LedgerStore
import com.moneymanager.localsettings.LocalSettings
import com.moneymanager.tasks.Progress
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame

class DatabasesTest {
    private val store = FakeStore()
    private val settings = MapSettings()
    private val databases = Databases(store, settings)

    @Test
    fun a_location_that_is_named_wins_over_the_one_opened_last() =
        runTest {
            store.present += setOf("stored", "explicit")
            settings.putString(KEY_LAST_DATABASE, "stored")

            assertEquals(Startup.Open("explicit"), databases.startup("explicit"))
            assertEquals(Startup.Create("new"), databases.startup("new"))
        }

    @Test
    fun the_database_opened_last_is_opened_again() =
        runTest {
            store.present += "stored"
            settings.putString(KEY_LAST_DATABASE, "stored")

            assertEquals(Startup.Open("stored"), databases.startup())
        }

    @Test
    fun a_person_chooses_when_the_one_opened_last_is_gone_or_there_is_none() =
        runTest {
            assertEquals(Startup.Choose(gone = null), databases.startup())

            settings.putString(KEY_LAST_DATABASE, "missing")

            assertEquals(Startup.Choose(gone = "missing"), databases.startup())
            assertFailsWith<LedgerOpenException> { databases.open("missing") }
            assertEquals(emptySet(), store.present)
        }

    @Test
    fun version_ones_last_database_is_neither_read_nor_written() =
        runTest {
            store.present += "old"
            settings.putString("lastDatabase", "old")

            assertEquals(Startup.Choose(gone = null), databases.startup())
            databases.create("new")

            assertEquals("old", settings.getString("lastDatabase"))
        }

    @Test
    fun opening_remembers_the_database_and_lists_the_newest_first() =
        runTest {
            val first = databases.create("first")
            val second = databases.create("second")

            assertSame(second, databases.current.value)
            assertEquals(listOf("first"), store.closed)
            assertEquals("second", settings.getString(KEY_LAST_DATABASE))
            assertEquals(listOf("second", "first"), databases.known())

            databases.open(first.location)
            store.present -= "second"

            assertEquals(listOf("first"), databases.known())
        }

    @Test
    fun a_switch_that_fails_leaves_the_old_database_open() =
        runTest {
            val first = databases.create("first")
            store.broken += "broken"
            store.present += "broken"

            assertFailsWith<LedgerOpenException> { databases.open("broken") }

            assertSame(first, databases.current.value)
            assertEquals(emptyList(), store.closed)
            assertEquals("first", settings.getString(KEY_LAST_DATABASE))
        }

    @Test
    fun opening_the_open_database_keeps_it_and_creating_over_it_is_refused() =
        runTest {
            val first = databases.create("first")

            assertSame(first, databases.open("first"))
            assertFailsWith<LedgerOpenException> { databases.create("first") }
            assertEquals(emptyList(), store.closed)
        }

    @Test
    fun closing_keeps_it_as_the_one_to_open_next() =
        runTest {
            databases.create("first")

            databases.close()

            assertNull(databases.current.value)
            assertEquals(listOf("first"), store.closed)
            assertEquals(Startup.Open("first"), databases.startup())
        }

    @Test
    fun the_hooks_run_before_opening_and_before_closing() =
        runTest {
            val events = mutableListOf<String>()
            val hooks =
                object : DatabaseHooks {
                    override suspend fun canBring(location: String) = location == "cloud"

                    override suspend fun beforeOpening(
                        location: String,
                        onProgress: (Progress) -> Unit,
                    ) {
                        events += "opening $location"
                        store.present += location
                    }

                    override suspend fun beforeClosing(ledger: Ledger) {
                        events += "closing ${ledger.location}"
                    }
                }
            settings.putString(KEY_LAST_DATABASE, "cloud")
            val hooked = Databases(store, settings, hooks)

            assertEquals(Startup.Open("cloud"), hooked.startup())
            hooked.open("cloud")
            hooked.close()

            assertEquals(listOf("opening cloud", "closing cloud"), events)
        }

    @Test
    fun a_database_that_is_gone_stays_listed_until_it_is_taken_off() =
        runTest {
            databases.create("first")
            databases.create("second")
            store.present -= "first"

            assertEquals(
                listOf(KnownDatabase("second", isThere = true, isOpen = true), KnownDatabase("first", isThere = false, isOpen = false)),
                databases.listed(),
            )

            databases.forget("first")

            assertEquals(listOf("second"), databases.listed().map { it.location })
            assertFailsWith<IllegalArgumentException> { databases.forget("second") }
        }
}

private class MapSettings : LocalSettings {
    private val values = mutableMapOf<String, String>()

    override fun getString(key: String): String? = values[key]

    override fun putString(
        key: String,
        value: String,
    ) {
        values[key] = value
    }

    override fun remove(key: String) {
        values -= key
    }
}

private class FakeStore : LedgerStore {
    val present = mutableSetOf<String>()
    val broken = mutableSetOf<String>()
    val closed = mutableListOf<String>()

    override suspend fun exists(location: String) = location in present

    override suspend fun open(location: String): Ledger {
        if (location in broken) throw LedgerOpenException("This file is not a Money Manager database.")
        present += location
        val driver = NoDriver { closed += location }
        return Ledger(location, driver, this) { ByteArray(0) }
    }

    override suspend fun replace(
        location: String,
        image: ByteArray,
    ) = error("Nothing is replaced here")

    override suspend fun delete(location: String) = error("Nothing is deleted here")
}

/** These tests run no statement, so nothing but closing does anything. */
private class NoDriver(
    private val onClose: () -> Unit,
) : SqlDriver {
    override fun close() = onClose()

    override fun <R> executeQuery(
        identifier: Int?,
        sql: String,
        mapper: (SqlCursor) -> QueryResult<R>,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<R> = error("No statements here")

    override fun execute(
        identifier: Int?,
        sql: String,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<Long> = error("No statements here")

    override fun newTransaction(): QueryResult<Transacter.Transaction> = error("No transactions here")

    override fun currentTransaction(): Transacter.Transaction? = null

    override fun addListener(
        vararg queryKeys: String,
        listener: Query.Listener,
    ) = Unit

    override fun removeListener(
        vararg queryKeys: String,
        listener: Query.Listener,
    ) = Unit

    override fun notifyListeners(vararg queryKeys: String) = Unit
}

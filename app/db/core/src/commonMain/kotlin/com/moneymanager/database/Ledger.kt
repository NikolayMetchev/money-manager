package com.moneymanager.database

import app.cash.sqldelight.Query
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.db.SqlDriver
import com.moneymanager.coroutines.ioDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** An open database, which stays open until [close]. */
class Ledger(
    val location: String,
    driver: SqlDriver,
    /** Where it is kept, which [onCopy] puts the copy beside. */
    internal val store: LedgerStore,
    /** Where its statements run. Whoever makes many of them does better to go there once. */
    val dispatcher: CoroutineDispatcher = ioDispatcher,
    private val takeImage: suspend () -> ByteArray,
) : AutoCloseable {
    /** For statements such as read-only SQL and file maintenance that need to bypass the write lock. */
    internal val driver = driver.withQueryTiming()
    internal val gate = WriteGate(this.driver, dispatcher)

    /** Every read and write of the app goes through this, so [lockWrites] holds for all of them. */
    val database: LedgerDatabase = LedgerDatabase(gate)

    /** Why nothing can be changed, or null when it can. */
    val writeLock: String? get() = gate.locked

    /** [writeLock] as it changes. */
    val writeLocks: StateFlow<String?> = gate.locks

    /** From now on every write fails with [LedgerLockedException] giving [reason]. Reading goes on. */
    fun lockWrites(reason: String) {
        gate.externalLock = reason
    }

    fun unlockWrites() {
        gate.externalLock = null
    }

    val externalWriteLock: String? get() = gate.externalLock
    val externalWriteLocks: Flow<String?> get() = gate.externalLocks

    /** Used by the session to check and update matching rules while ordinary writes are blocked. */
    val databaseForRules: LedgerDatabase = LedgerDatabase(gate, forRules = true)

    fun lockForRules(reason: String?) {
        gate.lockForRules(reason)
    }

    /** The random value that each transaction changing a row replaces, by which two copies are told apart. */
    suspend fun mark(): String =
        database.read.ledgerQueries
            .mark()
            .awaitAsOne()

    /**
     * The [mark] now, and again after every save through this ledger. A save by another program isn't seen. It ends
     * quietly when the ledger is closed.
     */
    fun marks(): Flow<String> =
        callbackFlow {
            val query = database.read.ledgerQueries.mark()
            val listener = Query.Listener { val _ = trySend(Unit) }
            query.addListener(listener)
            val _ = trySend(Unit)
            awaitClose { query.removeListener(listener) }
        }.conflate()
            .map { mark() }
            .catch { if (!isClosed) throw it }
            .distinctUntilChanged()

    /** A compacted copy of the whole database, as the bytes of a database file. It is taken under a write lock too. */
    suspend fun image(): ByteArray = takeImage()

    var isClosed: Boolean = false
        private set

    override fun close() {
        isClosed = true
        gate.driver.close()
    }
}

/**
 * Where a platform keeps its databases, and how one is opened. A location is what the platform names a database by: a
 * path on a computer and on Android, a name in the browser.
 */
interface LedgerStore {
    /** [location] in the form that is remembered, which names the same database wherever it is read from. */
    fun canonical(location: String): String = location

    suspend fun exists(location: String): Boolean

    /**
     * Opens the database at [location], or creates it if there is none. Whether it is there decides which, never what is
     * in it. Throws [LedgerOpenException] on anything else that is there, and leaves that as it was.
     */
    suspend fun open(location: String): Ledger

    /**
     * Puts the database [image] at [location], which must not be open, in the place of what is there. It happens as a
     * whole or not at all. Throws [LedgerOpenException] when [image] isn't a database of this app.
     */
    suspend fun replace(
        location: String,
        image: ByteArray,
    )

    /**
     * Writes a copy of the open [ledger] to [location], where there is nothing yet. A store that keeps files writes it there
     * without holding the database in memory.
     */
    suspend fun copy(
        ledger: Ledger,
        location: String,
    ) = replace(location, ledger.image())

    /** Deletes the database at [location], which must not be open. */
    suspend fun delete(location: String)

    /** The databases that can be listed, for a platform without a file dialog. */
    suspend fun stored(): List<String> = emptyList()

    /** Where a database called [name] would be, next to the one at [location]. */
    fun beside(
        location: String,
        name: String,
    ): String = name
}

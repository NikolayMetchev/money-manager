package com.moneymanager.database

import app.cash.sqldelight.SuspendingTransacter
import app.cash.sqldelight.db.SqlDriver
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.database.sql.schema.MoneyManagerDatabase
import kotlinx.coroutines.CoroutineDispatcher

/** The driver of a ledger is for building its queries. Nothing else runs statements on it. */
@RequiresOptIn
annotation class LedgerDriverAccess

/**
 * The queries of every area over one [driver]. Those here [read]; those that write are in `app/db/writer`, which only the
 * import engine can depend on.
 */
class LedgerDatabase internal constructor(
    gate: WriteGate,
    forRules: Boolean = false,
) : SuspendingTransacter by MoneyManagerDatabase(if (forRules) gate.rulesDriver else gate.driver) {
    constructor(driver: SqlDriver, dispatcher: CoroutineDispatcher = ioDispatcher) : this(WriteGate(driver, dispatcher))

    @LedgerDriverAccess
    val driver: SqlDriver = if (forRules) gate.rulesDriver else gate.driver

    @OptIn(LedgerDriverAccess::class)
    val read = ReadQueries(driver)
    private val readCache = LedgerReadCache(this, gate)

    /**
     * Reuses a result for the ledger mark visible in the current transaction.
     * The loader may run ledger queries, and must keep the transaction on its thread.
     */
    suspend fun <T : Any> cachedRead(
        key: LedgerReadKey<T>,
        load: suspend () -> T,
    ): T = readCache.get(key) { load() }

    /** Lets a loader reuse parts of the previous committed result when the ledger mark changes. */
    suspend fun <T : Any> cachedReadWithPrevious(
        key: LedgerReadKey<T>,
        load: suspend (T?) -> T,
    ): T = readCache.get(key, load)
}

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
}

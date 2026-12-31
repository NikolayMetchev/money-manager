package com.moneymanager.database

import app.cash.sqldelight.db.use
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.moneymanager.database.sql.schema.MoneyManagerDatabase
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/** For tests, which read and save on the thread that asks: a database in memory has one connection to share. */
suspend fun <T> withInMemoryLedger(
    dispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
    block: suspend (LedgerDatabase) -> T,
): T =
    LedgerDriver(JdbcSqliteDriver.IN_MEMORY, ledgerProperties()).withQueryTiming().use { driver ->
        MoneyManagerDatabase.Schema.create(driver).await()
        block(LedgerDatabase(driver, dispatcher))
    }

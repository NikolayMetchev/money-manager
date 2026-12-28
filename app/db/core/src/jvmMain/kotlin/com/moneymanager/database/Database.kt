package com.moneymanager.database

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.moneymanager.database.sql.schema.MoneyManagerDatabase

suspend fun <T> withInMemoryLedger(block: suspend (LedgerDatabase) -> T): T =
    LedgerDriver(JdbcSqliteDriver.IN_MEMORY, ledgerProperties()).use { driver ->
        MoneyManagerDatabase.Schema.create(driver).await()
        block(LedgerDatabase(driver))
    }

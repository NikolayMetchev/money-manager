package com.moneymanager.core.db

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.moneymanager.core.db.sql.MoneyManagerDatabase

suspend fun <T> withInMemoryLedger(block: suspend (MoneyManagerDatabase) -> T): T =
    LedgerDriver(JdbcSqliteDriver.IN_MEMORY, ledgerProperties()).use { driver ->
        MoneyManagerDatabase.Schema.create(driver).await()
        block(MoneyManagerDatabase(driver))
    }

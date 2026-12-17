package com.moneymanager.core.db

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.moneymanager.core.db.sql.MoneyManagerDatabase

suspend fun <T> withInMemoryLedger(block: suspend (MoneyManagerDatabase) -> T): T =
    JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { driver ->
        driver.execute(null, "PRAGMA foreign_keys = ON", 0)
        MoneyManagerDatabase.Schema.create(driver).await()
        block(MoneyManagerDatabase(driver))
    }

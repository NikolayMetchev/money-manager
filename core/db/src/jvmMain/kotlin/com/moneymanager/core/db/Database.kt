package com.moneymanager.core.db

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.moneymanager.core.db.sql.MoneyManagerDatabase

suspend fun <T> withInMemoryLedger(block: suspend (MoneyManagerDatabase) -> T): T {
    val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
    try {
        driver.execute(null, "PRAGMA foreign_keys = ON", 0)
        MoneyManagerDatabase.Schema.create(driver).await()
        return block(MoneyManagerDatabase(driver))
    } finally {
        driver.close()
    }
}

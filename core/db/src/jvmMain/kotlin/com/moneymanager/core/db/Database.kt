package com.moneymanager.core.db

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import java.util.Properties

suspend fun <T> withInMemoryLedger(block: suspend (MoneyManagerDatabase) -> T): T =
    withLedger(JdbcSqliteDriver.IN_MEMORY, create = true, block = block)

internal suspend fun <T> withLedger(
    url: String,
    create: Boolean,
    block: suspend (MoneyManagerDatabase) -> T,
): T =
    JdbcSqliteDriver(url, Properties().apply { setProperty("foreign_keys", "true") }).use { driver ->
        if (create) MoneyManagerDatabase.Schema.create(driver).await()
        block(MoneyManagerDatabase(driver))
    }

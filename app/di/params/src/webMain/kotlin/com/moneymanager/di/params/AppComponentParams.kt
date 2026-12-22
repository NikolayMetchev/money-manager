package com.moneymanager.di.params

import com.moneymanager.sqlite3.driver.SqliteChannel

actual class AppComponentParams(
    /** The way to the database worker, which the browser app starts once (`WorkerSqliteChannel`). */
    val sqliteChannel: SqliteChannel,
)

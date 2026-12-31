package com.moneymanager.database

import app.cash.sqldelight.db.SqlDriver

/** Compact a ledger in place or write a consistent compact SQLite image to a fresh destination. */
suspend fun compactLedger(
    driver: SqlDriver,
    destination: String? = null,
) {
    val timed = driver.withQueryTiming()
    if (destination == null) {
        timed.execute(null, "VACUUM", 0).await()
    } else {
        timed.execute(null, "VACUUM INTO ?", 1) { bindString(0, destination) }.await()
    }
}

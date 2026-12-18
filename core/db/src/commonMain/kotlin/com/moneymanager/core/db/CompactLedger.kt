package com.moneymanager.core.db

import app.cash.sqldelight.db.SqlDriver

/** Compact a ledger in place before exporting it from a storage backend without filesystem paths. */
suspend fun compactLedger(driver: SqlDriver) {
    driver.execute(null, "VACUUM", 0).await()
}

/** Write a consistent compact SQLite database image to a new file on a filesystem-capable backend. */
suspend fun writeCompactLedger(
    driver: SqlDriver,
    destination: String,
) {
    driver.execute(null, "VACUUM INTO ?", 1) { bindString(0, destination) }.await()
}

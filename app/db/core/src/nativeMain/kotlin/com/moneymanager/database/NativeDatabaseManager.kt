package com.moneymanager.database

import app.cash.sqldelight.db.SqlDriver
import com.moneymanager.domain.model.CurrencyExportEntry
import com.moneymanager.sqlite3.driver.fileSqliteDriver
import kotlinx.coroutines.IO
import kotlinx.io.files.Path

/**
 * The native (CLI) [FileDatabaseManager]: SQLDelight's native driver over the SQLite bundled by
 * :utils:sqlite3. [FileDatabaseManager] creates the schema from the file's existence, the same rule the
 * desktop app uses.
 */
class NativeDatabaseManager(
    currenciesToSeed: () -> List<CurrencyExportEntry> = { emptyList() },
) : FileDatabaseManager(currenciesToSeed) {
    override fun openDriver(file: Path): SqlDriver = fileSqliteDriver(file, DatabaseConfig.BUSY_TIMEOUT_MS, writeAheadLog = true)
}

package com.moneymanager.database

import app.cash.sqldelight.db.SqlDriver
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.sqlite3.driver.fileSqliteDriver
import com.moneymanager.sqlite3.sqliteTableNames
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

/** Databases in files, in a native program.  `onCreate` fills a new one. */
class FileLedgerStore(
    dispatcher: CoroutineDispatcher = ioDispatcher,
    onCreate: suspend (LedgerDatabase) -> Unit = {},
) : FileBackedLedgerStore(dispatcher, onCreate) {
    override fun connect(path: Path): SqlDriver = fileSqliteDriver(path, BUSY_TIMEOUT_MILLIS, writeAheadLog = false)

    override fun detectFormat(path: Path): LedgerFormat = detectLedgerFormat(path)
}

private fun detectLedgerFormat(path: Path): LedgerFormat {
    if (!hasSqliteHeader(path)) return LedgerFormat.UNKNOWN
    // An immutable file is read without its write-ahead log, which holds what a crash or an open desktop app left there.
    val immutable = !SystemFileSystem.exists(Path("$path-wal"))
    val tables = timeSql("query", TABLE_NAMES) { sqliteTableNames(path.toString(), immutable) } ?: return LedgerFormat.UNKNOWN
    return ledgerFormat(tables)
}

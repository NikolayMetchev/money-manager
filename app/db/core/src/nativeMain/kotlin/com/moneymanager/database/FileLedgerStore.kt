package com.moneymanager.database

import com.moneymanager.sqlite3.driver.fileSqliteDriver
import com.moneymanager.sqlite3.sqliteTableNames
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

/** Databases in files, in a native program.  `onCreate` fills a new one. */
class FileLedgerStore(
    private val onCreate: suspend (LedgerDatabase) -> Unit = {},
) : LedgerStore {
    override fun canonical(location: String): String = absoluteLocation(location)

    override suspend fun exists(location: String): Boolean = ledgerFileExists(Path(canonical(location)))

    override suspend fun open(location: String): Ledger {
        val path = Path(canonical(location))
        return openLedger(
            store = this,
            location = path.toString(),
            exists = ledgerFileExists(path),
            format = { detectLedgerFormat(path) },
            connect = {
                createParentDirectories(path)
                fileSqliteDriver(path, BUSY_TIMEOUT_MILLIS, writeAheadLog = false)
            },
            delete = { deleteLedgerFiles(path) },
            onCreate = onCreate,
            image = { fileImage(it, path) },
        )
    }

    override suspend fun replace(
        location: String,
        image: ByteArray,
    ) {
        replaceLedgerFile(Path(canonical(location)), image, ::detectLedgerFormat) { open(location).use { it.mark() } }
    }

    override suspend fun copy(
        ledger: Ledger,
        location: String,
    ) = compactLedger(ledger.driver, canonical(location))

    override suspend fun delete(location: String) = deleteLedgerFiles(Path(canonical(location)))

    override fun beside(
        location: String,
        name: String,
    ): String = besideFile(canonical(location), name)
}

private fun detectLedgerFormat(path: Path): LedgerFormat {
    if (!hasSqliteHeader(path)) return LedgerFormat.UNKNOWN
    // An immutable file is read without its write-ahead log, which holds what a crash or an open desktop app left there.
    val immutable = !SystemFileSystem.exists(Path("$path-wal"))
    val tables = sqliteTableNames(path.toString(), immutable) ?: return LedgerFormat.UNKNOWN
    return ledgerFormat(tables)
}

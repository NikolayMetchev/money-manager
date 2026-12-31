package com.moneymanager.database

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.moneymanager.coroutines.ioDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import java.io.File
import java.util.Properties

/** Databases in files, on the desktop.  `onCreate` fills a new one. */
class FileLedgerStore(
    dispatcher: CoroutineDispatcher = ioDispatcher,
    onCreate: suspend (LedgerDatabase) -> Unit = {},
) : FileBackedLedgerStore(dispatcher, onCreate) {
    override fun connect(path: Path): SqlDriver = LedgerDriver("jdbc:sqlite:$path", ledgerProperties())

    override fun detectFormat(path: Path): LedgerFormat = detectLedgerFormat(path)

    // Page by page is several times as quick as writing a compacted copy, which a copy to work on has no use for.
    override suspend fun copy(
        ledger: Ledger,
        location: String,
    ) = (ledger.driver.delegate as LedgerDriver).backupTo(canonical(location))
}

suspend fun <T> withFileLedger(
    path: Path,
    block: suspend (LedgerDatabase) -> T,
): T = FileLedgerStore().open(path.toString()).use { block(it.database) }

internal fun ledgerProperties(): Properties =
    Properties().apply {
        setProperty("foreign_keys", "true")
        setProperty("busy_timeout", BUSY_TIMEOUT_MILLIS.toString())
        // So that pages go on reading what is saved while a long save writes. It is kept in the file.
        setProperty("journal_mode", "WAL")
    }

private fun detectLedgerFormat(path: Path): LedgerFormat {
    if (!hasSqliteHeader(path)) return LedgerFormat.UNKNOWN
    // Through File, which writes a Windows path as "/C:/…": a URI made of "C:\…" takes the drive for a scheme and has no
    // path at all.
    val encodedPath = File(path.toString()).toURI().rawSchemeSpecificPart
    // An immutable file is read without its write-ahead log, which holds what a crash left there.
    val immutable = if (SystemFileSystem.exists(Path("$path-wal"))) "" else "&immutable=1"
    return JdbcSqliteDriver("jdbc:sqlite:file:$encodedPath?mode=ro$immutable").withQueryTiming().use { driver ->
        ledgerFormat(
            driver
                .executeQuery(null, TABLE_NAMES, { cursor ->
                    QueryResult.Value(
                        buildSet {
                            while (cursor.next().value) add(checkNotNull(cursor.getString(0)))
                        },
                    )
                }, 0)
                .value,
        )
    }
}

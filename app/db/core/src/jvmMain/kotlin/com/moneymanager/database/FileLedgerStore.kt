package com.moneymanager.database

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.moneymanager.database.sql.MoneyManagerDatabase
import kotlinx.io.files.Path
import java.io.File
import java.util.Properties

/** Databases in files, on the desktop.  `onCreate` fills a new one. */
class FileLedgerStore(
    private val onCreate: suspend (MoneyManagerDatabase) -> Unit = {},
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
                LedgerDriver("jdbc:sqlite:$path", ledgerProperties())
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

    // Page by page is several times as quick as writing a compacted copy, which a copy to work on has no use for.
    override suspend fun copy(
        ledger: Ledger,
        location: String,
    ) = (ledger.driver as LedgerDriver).backupTo(canonical(location))

    override suspend fun delete(location: String) = deleteLedgerFiles(Path(canonical(location)))

    override fun beside(
        location: String,
        name: String,
    ): String = besideFile(canonical(location), name)
}

suspend fun <T> withFileLedger(
    path: Path,
    block: suspend (MoneyManagerDatabase) -> T,
): T = FileLedgerStore().open(path.toString()).use { block(it.database) }

internal fun ledgerProperties(): Properties =
    Properties().apply {
        setProperty("foreign_keys", "true")
        setProperty("busy_timeout", BUSY_TIMEOUT_MILLIS.toString())
    }

private fun detectLedgerFormat(path: Path): LedgerFormat {
    if (!hasSqliteHeader(path)) return LedgerFormat.UNKNOWN
    // Through File, which writes a Windows path as "/C:/…": a URI made of "C:\…" takes the drive for a scheme and has no
    // path at all.
    val encodedPath = File(path.toString()).toURI().rawSchemeSpecificPart
    return JdbcSqliteDriver("jdbc:sqlite:file:$encodedPath?mode=ro&immutable=1").use { driver ->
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

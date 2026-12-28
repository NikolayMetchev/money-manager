package com.moneymanager.database

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import androidx.sqlite.db.SupportSQLiteDatabase
import app.cash.sqldelight.async.coroutines.synchronous
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.moneymanager.database.sql.schema.MoneyManagerDatabase
import kotlinx.io.files.Path

/** Databases in files, on Android. A location is a name among the app's databases, or a full path. */
class AndroidLedgerStore(
    private val context: Context,
    private val onCreate: suspend (LedgerDatabase) -> Unit = {},
) : LedgerStore {
    override fun canonical(location: String): String = context.getDatabasePath(location).absolutePath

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
                AndroidSqliteDriver(
                    schema = MoneyManagerDatabase.Schema.synchronous(),
                    context = context,
                    name = path.toString(),
                    callback = KeepAsIs,
                )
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

/**
 * Leaves creating to [openLedger], which goes by whether the file exists and not by `user_version`: a database made on
 * a computer has none.
 */
private object KeepAsIs : AndroidSqliteDriver.Callback(MoneyManagerDatabase.Schema.synchronous()) {
    override fun onConfigure(db: SupportSQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SupportSQLiteDatabase) = Unit

    override fun onUpgrade(
        db: SupportSQLiteDatabase,
        oldVersion: Int,
        newVersion: Int,
    ) = Unit

    // Android's own handler deletes a database it takes to be broken.
    override fun onCorruption(db: SupportSQLiteDatabase) = Unit
}

private fun detectLedgerFormat(path: Path): LedgerFormat {
    if (!hasSqliteHeader(path)) return LedgerFormat.UNKNOWN
    return try {
        // The empty error handler keeps the default one from deleting the file.
        SQLiteDatabase.openDatabase(path.toString(), null, SQLiteDatabase.OPEN_READONLY) {}.use { database ->
            database.rawQuery(TABLE_NAMES, null).use { cursor ->
                ledgerFormat(buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) })
            }
        }
    } catch (_: SQLiteException) {
        LedgerFormat.UNKNOWN
    }
}

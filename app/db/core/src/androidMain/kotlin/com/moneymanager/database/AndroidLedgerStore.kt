package com.moneymanager.database

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import androidx.sqlite.db.SupportSQLiteDatabase
import app.cash.sqldelight.async.coroutines.synchronous
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.database.sql.schema.MoneyManagerDatabase
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.io.files.Path

/** Databases in files, on Android. A location is a name among the app's databases, or a full path. */
class AndroidLedgerStore(
    private val context: Context,
    dispatcher: CoroutineDispatcher = ioDispatcher,
    onCreate: suspend (LedgerDatabase) -> Unit = {},
) : FileBackedLedgerStore(dispatcher, onCreate) {
    override fun canonical(location: String): String = context.getDatabasePath(location).absolutePath

    override fun connect(path: Path): SqlDriver =
        AndroidSqliteDriver(
            schema = MoneyManagerDatabase.Schema.synchronous(),
            context = context,
            name = path.toString(),
            callback = KeepAsIs,
        )

    override fun detectFormat(path: Path): LedgerFormat = detectLedgerFormat(path)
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
            timeSql("query", TABLE_NAMES) {
                database.rawQuery(TABLE_NAMES, null).use { cursor ->
                    ledgerFormat(buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) })
                }
            }
        }
    } catch (_: SQLiteException) {
        LedgerFormat.UNKNOWN
    }
}

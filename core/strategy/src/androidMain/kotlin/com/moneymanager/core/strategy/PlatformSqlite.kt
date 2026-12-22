package com.moneymanager.core.strategy

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import java.io.IOException
import java.math.RoundingMode
import java.nio.file.Files

actual fun platformSqliteFiles(): SqliteFiles? = AndroidSqliteFiles

private object AndroidSqliteFiles : SqliteFiles {
    override suspend fun <T> open(
        bytes: ByteArray,
        read: suspend (SqliteFile) -> T,
    ): T {
        val snapshot = sqliteSnapshot(bytes)
        val directory = Files.createTempDirectory("mm-import-")
        try {
            val file = directory.resolve("snapshot.sqlite")
            Files.write(file, snapshot)
            return SQLiteDatabase
                .openDatabase(file.toString(), null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS)
                .use { database ->
                    database.execPerConnectionSQL("PRAGMA trusted_schema=OFF", null)
                    database.execPerConnectionSQL("PRAGMA query_only=ON", null)
                    database.setCustomScalarFunction("decimal_ratio") { value ->
                        value?.let { ratio ->
                            ratio
                                .substringBefore('/')
                                .toBigDecimal()
                                .divide(ratio.substringAfter('/').toBigDecimal(), RATIO_SCALE, RoundingMode.HALF_EVEN)
                                .stripTrailingZeros()
                                .toPlainString()
                        }
                    }
                    read(AndroidSqliteFile(database))
                }
        } catch (failure: SQLiteException) {
            throw IllegalArgumentException(failure.message ?: "SQLite refused the query", failure)
        } catch (failure: IOException) {
            throw IllegalArgumentException(failure.message ?: "Could not open the SQLite snapshot", failure)
        } finally {
            Files.newDirectoryStream(directory).use { entries -> entries.forEach(Files::deleteIfExists) }
            Files.deleteIfExists(directory)
        }
    }
}

private class AndroidSqliteFile(
    private val database: SQLiteDatabase,
) : SqliteFile {
    override suspend fun query(sql: String): QueryResult =
        try {
            database.rawQuery(androidRatio(oneSelect(sql)), null).use { cursor ->
                val columns = cursor.columnNames.toList()
                val rows =
                    buildList {
                        while (cursor.moveToNext()) {
                            add(
                                columns.indices.map { index ->
                                    if (cursor.getType(index) ==
                                        Cursor.FIELD_TYPE_BLOB
                                    ) {
                                        cursor.getBlob(index).toHexString()
                                    } else {
                                        cursor.getString(index)
                                    }
                                },
                            )
                        }
                    }
                QueryResult(columns, rows)
            }
        } catch (failure: SQLiteException) {
            throw IllegalArgumentException(failure.message ?: "SQLite refused the query", failure)
        }
}

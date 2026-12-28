@file:OptIn(ExperimentalForeignApi::class)

package com.moneymanager.sqlite3

import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value

private const val SQLITE_ROW = 100
private const val SQLITE_DONE = 101

/**
 * The tables of the database file at the absolute [path], or null when SQLite can't read it. It is opened read-only, and
 * unless its write-ahead log is there to be read too, as immutable, so that nothing is written beside it.
 */
fun sqliteTableNames(
    path: String,
    immutable: Boolean,
): Set<String>? {
    val escaped =
        path
            .replace('\\', '/')
            .replace("%", "%25")
            .replace("?", "%3f")
            .replace("#", "%23")
    val rooted = if (escaped.startsWith("/")) escaped else "/$escaped"
    val database = mm_sqlite_open_read_only(if (immutable) "file://$rooted?immutable=1" else "file://$rooted?mode=ro") ?: return null
    try {
        return memScoped {
            val statement = alloc<COpaquePointerVar>()
            val sql = "SELECT name FROM sqlite_master WHERE type = 'table'"
            if (sqlite3_prepare_v2(database, sql, -1, statement.ptr, null) != 0) return@memScoped null
            val tables = mutableSetOf<String>()
            var result = sqlite3_step(statement.value)
            while (result == SQLITE_ROW) {
                mm_sqlite_column_text(statement.value, 0)?.let { tables += it.toKString() }
                result = sqlite3_step(statement.value)
            }
            sqlite3_finalize(statement.value)
            tables.takeIf { result == SQLITE_DONE }
        }
    } finally {
        sqlite3_close(database)
    }
}

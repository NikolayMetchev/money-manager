@file:OptIn(ExperimentalForeignApi::class)

package com.moneymanager.sqlite3

import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned

/** An independent, read-only SQLite database. The caller owns the returned connection. */
fun openSqliteSnapshot(bytes: ByteArray): COpaquePointer? =
    if (bytes.isEmpty()) null else bytes.usePinned { mm_sqlite_snapshot(it.addressOf(0), bytes.size.toLong()) }

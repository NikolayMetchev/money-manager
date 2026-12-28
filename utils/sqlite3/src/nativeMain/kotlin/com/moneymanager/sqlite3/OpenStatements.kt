@file:OptIn(ExperimentalForeignApi::class)

package com.moneymanager.sqlite3

import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.ExperimentalForeignApi

/** Finalizes every statement still open on [database], a `sqlite3*`, so that closing it closes its file too. */
fun finalizeOpenStatements(database: COpaquePointer) {
    while (true) sqlite3_finalize(sqlite3_next_stmt(database, null) ?: return)
}

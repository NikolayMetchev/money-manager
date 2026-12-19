package com.moneymanager.core.db

import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.files.isRegularFile
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

suspend fun <T> withFileLedger(
    path: Path,
    block: suspend (MoneyManagerDatabase) -> T,
): T {
    val exists = isRegularFile(path)
    if (exists) {
        when (detectLedgerFormat(path)) {
            LedgerFormat.LEGACY -> throw LedgerOpenException("This is a Money Manager 1 database. Open it in Money Manager 1.")
            LedgerFormat.UNKNOWN -> throw LedgerOpenException("This file is not a Money Manager database.")
            LedgerFormat.V2 -> Unit
        }
    }
    path.parent?.let { SystemFileSystem.createDirectories(it) }
    return withLedger("jdbc:sqlite:$path", create = !exists, block = block)
}

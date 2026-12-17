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
    path.parent?.let { SystemFileSystem.createDirectories(it) }
    return withLedger("jdbc:sqlite:$path", create = !exists, block = block)
}

package com.moneymanager.core.db

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.moneymanager.files.absolutePath
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

/** Writes a compact, consistent copy to a fresh destination. SQLite refuses to replace an existing file. */
fun snapshotLedger(
    source: Path,
    destination: Path,
) {
    val from = absolutePath(source)
    val to = absolutePath(destination)
    require(SystemFileSystem.metadataOrNull(from)?.isRegularFile == true) { "Ledger does not exist: $from" }
    require(SystemFileSystem.metadataOrNull(to) == null) { "Backup destination already exists: $to" }
    JdbcSqliteDriver("jdbc:sqlite:$from").use { driver ->
        driver.execute(null, "VACUUM INTO ?", 1) { bindString(0, to.toString()) }
    }
}

package com.moneymanager.core.db

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.moneymanager.files.absolutePath
import kotlinx.io.files.Path
import java.net.URI

internal enum class LedgerFormat { V2, LEGACY, UNKNOWN }

internal fun detectLedgerFormat(path: Path): LedgerFormat {
    val encodedPath = URI(null, null, absolutePath(path).toString(), null).rawPath
    return JdbcSqliteDriver("jdbc:sqlite:file:$encodedPath?mode=ro&immutable=1").use { driver ->
        val tables =
            driver
                .executeQuery(null, "SELECT name FROM sqlite_master WHERE type = 'table'", { cursor ->
                    QueryResult.Value(
                        buildSet {
                            while (cursor.next().value) add(checkNotNull(cursor.getString(0)))
                        },
                    )
                }, 0)
                .value
        when {
            "database_mark" in tables && "ledger_transaction" in tables -> LedgerFormat.V2
            "account" in tables && "transfer" in tables -> LedgerFormat.LEGACY
            else -> LedgerFormat.UNKNOWN
        }
    }
}

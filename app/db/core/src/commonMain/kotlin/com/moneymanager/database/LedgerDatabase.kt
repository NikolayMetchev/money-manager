package com.moneymanager.database

import app.cash.sqldelight.SuspendingTransacter
import app.cash.sqldelight.db.SqlDriver
import com.moneymanager.database.sql.schema.MoneyManagerDatabase

/** The queries of every area over one [driver]: those that [read] apart from those that [write]. */
class LedgerDatabase(
    driver: SqlDriver,
) : SuspendingTransacter by MoneyManagerDatabase(driver) {
    val read = ReadQueries(driver)
    val write = WriteQueries(driver)

    private val connection = driver

    /** Queries kept outside this module, such as those only tests make, over the same driver. */
    fun <T> over(queries: (SqlDriver) -> T): T = queries(connection)
}

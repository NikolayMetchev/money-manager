package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import kotlinx.datetime.LocalDate

/** Adds the movements the sources tag with a figure in a closed date range. */
suspend fun MoneyManagerDatabase.movementTotal(
    subject: String,
    figure: String,
    from: LocalDate,
    through: LocalDate,
): BigDecimal {
    require(from <= through) { "Invalid figure date range" }
    return this.reconciliationQueries
        .movementsForFigure(from.toString(), through.toString(), subject, figure)
        .awaitAsList()
        .fold(BigDecimal.ZERO) { sum, value -> sum + BigDecimal(value) }
}

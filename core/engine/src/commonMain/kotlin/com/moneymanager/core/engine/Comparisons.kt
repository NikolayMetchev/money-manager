package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.core.db.sql.MoneyManagerDatabase

/** The latest surviving source for each comparison. */
suspend fun MoneyManagerDatabase.currentComparisonSources(): Map<Long, Long> =
    this.reconciliationQueries
        .activeComparisonSources()
        .awaitAsList()
        .distinctBy { it.comparison_id }
        .associate { it.comparison_id to it.source_id }

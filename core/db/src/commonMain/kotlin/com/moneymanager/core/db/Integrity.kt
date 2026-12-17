package com.moneymanager.core.db

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.core.db.sql.MoneyManagerDatabase

/** Checks invariants that cannot be expressed as a constraint on one row. */
suspend fun MoneyManagerDatabase.integrityProblems(): List<String> =
    buildList {
        val queries = this@integrityProblems.ledgerQueries
        if (queries.mark().awaitAsOneOrNull() == null) add("The database has no mark")
        for (id in queries.linesWithoutRows().awaitAsList()) {
            add("Record line $id has no source row")
        }
    }

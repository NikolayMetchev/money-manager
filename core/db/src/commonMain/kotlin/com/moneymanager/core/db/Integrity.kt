package com.moneymanager.core.db

import app.cash.sqldelight.ExecutableQuery
import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.sql.MoneyManagerDatabase

/** Check all invariants that reflect persisted ledger data and cannot be expressed as one row's constraint. */
suspend fun MoneyManagerDatabase.integrityProblems(): List<String> =
    buildList {
        val queries = this@integrityProblems.ledgerQueries
        val integrity = this@integrityProblems.integrityChecksQueries
        if (queries.mark().awaitAsOneOrNull() == null) add("The database has no mark")
        for (id in queries.linesWithoutEvidence().awaitAsList()) {
            add("Record line $id has no source row or response path")
        }
        for (id in queries.mismatchedEvidenceLines().awaitAsList()) {
            add("Record line $id supports a leg from another transaction")
        }
        for (issue in integrity.logicalIssues().awaitAsList()) {
            add("${issue.problem}: ${issue.object_id}")
        }
        for (id in integrity.mergeCycles().awaitAsList()) add("Entity merge cycle: $id")
        for (id in integrity.categoryCycles().awaitAsList()) add("Category cycle: $id")
        for (id in integrity.unmatchedOwnLines().awaitAsList()) add("Own line $id is not matched")
        for (id in integrity.shownNameHistoryIssues().awaitAsList()) add("Entity $id has a shown name that does not match its history")
        for (id in integrity.feeAccountHistoryIssues().awaitAsList()) add("Account $id has a fee account that does not match its history")
        for (id in integrity.invalidActiveDecisionDetails().awaitAsList()) add("Decision $id has no or multiple active details")
        val exchanges = integrity.exchangeDeclarations().awaitAsList().groupBy { it.transaction_id }
        val legs = integrity.allLegsForIntegrity().awaitAsList().groupBy { it.transaction_id }
        for (id in integrity.transactionIds().awaitAsList()) {
            val movements = legs[id].orEmpty()
            if (movements.size < 2 || movements.map { (it.account_id to it.account) to (it.asset_id to it.asset) }.distinct().size < 2) {
                add("Transaction $id has fewer than two distinct account and asset pairs")
            }
            // Half of an exchange whose other half is in no file yet is no exchange: its asset adds up, against Unidentified.
            val declared = exchanges[id].orEmpty().map { it.asset }.toSet()
            val exchanged = declared.takeIf { it.size > 1 }.orEmpty()
            val exchangedTotals = mutableListOf<BigDecimal>()
            for ([asset, amounts] in movements.groupBy { it.asset_id to it.asset }) {
                val numbers = amounts.mapNotNull { runCatching { BigDecimal(it.amount) }.getOrNull() }
                if (numbers.size != amounts.size) {
                    add("Transaction $id has an invalid amount in $asset")
                } else {
                    val total = numbers.fold(BigDecimal.ZERO, BigDecimal::plus)
                    if (asset.second in exchanged) {
                        exchangedTotals += total
                    } else if (total.compareTo(BigDecimal.ZERO) != 0) {
                        add("Transaction $id does not balance in $asset")
                    }
                }
            }
            if (exchanged.isNotEmpty() &&
                (exchangedTotals.none { it < BigDecimal.ZERO } || exchangedTotals.none { it > BigDecimal.ZERO })
            ) {
                add("Transaction $id does not give and receive declared exchanged assets")
            }
        }
    }

/** SQLite provides the actual foreign-key audit, including links in tables without named readers. */
suspend fun foreignKeyProblems(driver: SqlDriver): List<String> {
    val query =
        object : ExecutableQuery<String>({ cursor ->
            "Foreign key violation in ${cursor.getString(0)} at row ${cursor.getLong(1)} referencing ${cursor.getString(2)}"
        }) {
            override fun <R> execute(mapper: (SqlCursor) -> QueryResult<R>): QueryResult<R> =
                driver.executeQuery(null, "PRAGMA foreign_key_check", mapper, 0)
        }
    return query.awaitAsList()
}

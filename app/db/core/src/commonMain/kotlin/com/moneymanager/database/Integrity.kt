package com.moneymanager.database

import app.cash.sqldelight.ExecutableQuery
import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import com.moneymanager.bigdecimal.BigDecimal

/** What a problem is about, so that it can be shown. */
enum class ProblemAbout { SOURCE, TRANSACTION, ENTITY, CATEGORY, LINE, OTHER }

/**
 * One thing that isn't as it should be: its [kind], which names nothing of a person's, and the number of the row that it
 * is [about]. A report holds only these.
 */
data class IntegrityProblem(
    val kind: String,
    val about: ProblemAbout,
    val number: Long? = null,
) {
    override fun toString(): String = if (number == null) kind else "$kind: $number"
}

/** Check all invariants that reflect persisted ledger data and cannot be expressed as one row's constraint. */
suspend fun LedgerDatabase.integrityProblems(): List<String> = integrityFindings().map { it.toString() }

/**
 * [integrityFindings], and what SQLite finds in links that aren't there any more. It only reads.
 */
suspend fun Ledger.ownCheck(): List<IntegrityProblem> =
    database.integrityFindings() +
        foreignKeyProblems(driver).map { IntegrityProblem(it.substringBefore(" at row "), ProblemAbout.OTHER) }

/** [integrityProblems], each as a kind and what it is about. */
suspend fun LedgerDatabase.integrityFindings(): List<IntegrityProblem> =
    buildList {
        val queries = this@integrityFindings.read.ledgerQueries
        val integrity = this@integrityFindings.read.integrityChecksQueries
        if (queries.mark().awaitAsOneOrNull() == null) add(IntegrityProblem("The database has no mark", ProblemAbout.OTHER))
        for (id in queries.linesWithoutEvidence().awaitAsList()) {
            add(IntegrityProblem("A record line has no source row or response path", ProblemAbout.LINE, id))
        }
        for (id in queries.mismatchedEvidenceLines().awaitAsList()) {
            add(IntegrityProblem("A record line supports a leg from another transaction", ProblemAbout.LINE, id))
        }
        for (issue in integrity.logicalIssues().awaitAsList()) {
            add(IntegrityProblem(issue.problem, ProblemAbout.valueOf(issue.about), issue.object_id))
        }
        for (id in integrity.mergeCycles().awaitAsList()) add(IntegrityProblem("Entity merge cycle", ProblemAbout.ENTITY, id))
        for (id in integrity.categoryCycles().awaitAsList()) add(IntegrityProblem("Category cycle", ProblemAbout.CATEGORY, id))
        for (id in integrity.unmatchedOwnLines().awaitAsList()) add(IntegrityProblem("An own line is not matched", ProblemAbout.LINE, id))
        for (id in integrity.shownNameHistoryIssues().awaitAsList()) {
            add(
                IntegrityProblem("A shown name does not match its history", ProblemAbout.ENTITY, id),
            )
        }
        val unreplayed = integrity.factHistoryDifferences().awaitAsList()
        for ([fact, entity] in unreplayed.map { it.fact to it.entity_id }.distinct()) {
            val what =
                when (fact) {
                    "IDENTIFIER" -> "An identifier"
                    "OWNER" -> "An owner"
                    else -> "A name"
                }
            add(IntegrityProblem("$what does not match its history", ProblemAbout.ENTITY, entity))
        }
        for (id in integrity.feeAccountHistoryIssues().awaitAsList()) {
            add(
                IntegrityProblem("A fee account does not match its history", ProblemAbout.ENTITY, id),
            )
        }
        for (id in integrity.invalidActiveDecisionDetails().awaitAsList()) {
            add(
                IntegrityProblem("A decision has no or multiple active details", ProblemAbout.OTHER, id),
            )
        }
        val exchanges = integrity.exchangeDeclarations().awaitAsList().groupBy { it.transaction_id }
        val legs = integrity.allLegsForIntegrity().awaitAsList().groupBy { it.transaction_id }
        for (id in integrity.transactionIds().awaitAsList()) {
            val movements = legs[id].orEmpty()
            if (movements.size < 2 || movements.map { (it.account_id to it.account) to (it.asset_id to it.asset) }.distinct().size < 2) {
                add(IntegrityProblem("A transaction has fewer than two distinct account and asset pairs", ProblemAbout.TRANSACTION, id))
            }
            // Half of an exchange whose other half is in no file yet is no exchange: its asset adds up, against Unidentified.
            // A source can call an asset what it was called then, so one that is known is the same by what it is, not its text.
            val declared = exchanges[id].orEmpty().distinctBy { it.asset_id ?: it.asset }
            val exchanged = declared.takeIf { it.size > 1 }.orEmpty()
            val exchangedTotals = mutableListOf<BigDecimal>()
            for ([asset, amounts] in movements.groupBy { it.asset_id to it.asset }) {
                val numbers = amounts.mapNotNull { runCatching { BigDecimal(it.amount) }.getOrNull() }
                if (numbers.size != amounts.size) {
                    add(IntegrityProblem("A transaction has an invalid amount", ProblemAbout.TRANSACTION, id))
                } else {
                    val total = numbers.fold(BigDecimal.ZERO, BigDecimal::plus)
                    if (exchanged.any { if (it.asset_id != null) it.asset_id == asset.first else it.asset == asset.second }) {
                        exchangedTotals += total
                    } else if (total.compareTo(BigDecimal.ZERO) != 0) {
                        add(IntegrityProblem("A transaction does not balance", ProblemAbout.TRANSACTION, id))
                    }
                }
            }
            if (exchanged.isNotEmpty() &&
                (exchangedTotals.none { it < BigDecimal.ZERO } || exchangedTotals.none { it > BigDecimal.ZERO })
            ) {
                add(
                    IntegrityProblem(
                        "A transaction does not give and receive the assets that it says it exchanged",
                        ProblemAbout.TRANSACTION,
                        id,
                    ),
                )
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

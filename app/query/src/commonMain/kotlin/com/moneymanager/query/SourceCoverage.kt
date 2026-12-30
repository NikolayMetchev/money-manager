package com.moneymanager.query

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.repository.repositories
import com.moneymanager.domain.model.accounts.survivor
import kotlinx.datetime.LocalDate

/** A source in use, and the days that its records are about. */
data class CoveringSource(
    val id: Long,
    val kind: SourceKind,
    val name: String,
    val strategy: String?,
    /** Null if it has no records. */
    val first: LocalDate?,
    val last: LocalDate?,
    /** Up to when a download fetched everything. Null for what isn't a download. */
    val reaches: LocalDate?,
)

/** The first and last day that a source is a statement of an account for. */
data class StatementDays(
    val source: Long,
    val first: LocalDate,
    val last: LocalDate,
)

/** One of one's own accounts, and the sources that are its statements. */
data class CoveredAccount(
    val id: Long,
    val name: String,
    val owners: Set<Long>,
    val statements: List<StatementDays>,
)

data class SourceCoverage(
    val sources: List<CoveringSource>,
    val accounts: List<CoveredAccount>,
)

internal suspend fun LedgerDatabase.sourceCoverageNow(): SourceCoverage {
    val reaches = reaches()
    val sources =
        sourceItems(only = 0).filter { it.state == SourceState.IN_USE }.map { source ->
            CoveringSource(
                source.id,
                source.kind,
                source.displayName,
                source.strategy,
                source.firstDate?.let(LocalDate::parse),
                source.lastDate?.let(LocalDate::parse),
                reaches[source.id],
            )
        }
    val merges = repositories.accounts.merges()
    val own = repositories.accounts.ownAccounts()
    val names =
        read.queriesQueries
            .allAccountNames()
            .awaitAsList()
            .associate { it.id to it.name }
    val owners =
        read.queriesQueries
            .everyOwner()
            .awaitAsList()
            .groupBy({ survivor(it.account_id, merges) }, { survivor(it.person_id, merges) })
    val statements =
        read.queriesQueries
            .coverageStatements()
            .awaitAsList()
            .groupBy({ survivor(it.account_id, merges) }, StatementDaysMapper::map)
    val accounts =
        own.mapNotNull { id ->
            names[id]?.let { name ->
                // An account that another was merged into has the statements of both.
                val days =
                    statements[id].orEmpty().groupBy { it.source }.map { [source, both] ->
                        StatementDays(source, both.minOf { it.first }, both.maxOf { it.last })
                    }
                CoveredAccount(id, name, owners[id].orEmpty().toSet(), days)
            }
        }
    return SourceCoverage(sources, accounts.sortedWith(compareBy({ it.name.lowercase() }, { it.id })))
}

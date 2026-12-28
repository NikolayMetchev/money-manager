package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.database.LedgerDatabase
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** How many accounts one query names at most. */
private const val CHUNK = 500

/** A payment that a person typed, and that a statement of its account doesn't list. */
data class NotListed(
    val record: Long,
    val transaction: Long,
    val date: LocalDate,
    /** The account whose statement covers that day. */
    val account: Long,
)

/**
 * The typed payments that only a person has, on a day that a statement of one of their accounts covers and was read after
 * they were typed (docs/v2/design/ui/todo.md, "You typed it, and the bank doesn't list it"). A statement covers the days
 * from its first record to its last, and a download also the days up to what it fetched. With [only], of that transaction.
 */
suspend fun LedgerDatabase.notListed(only: Long = 0): List<NotListed> =
    transactionWithResult {
        val typed = read.queriesQueries.typedAlone(only).awaitAsList()
        if (typed.isEmpty()) return@transactionWithResult emptyList()
        val merges =
            read.entitiesQueries
                .activeMerges()
                .awaitAsList()
                .associate { it.entity_id to it.into_entity_id }
        val lastRead =
            read.queriesQueries
                .sourcesLastRead()
                .awaitAsList()
                .associate { it.source_id to it.change_id }
        val reaches =
            read.queriesQueries.downloadReach().awaitAsList().associate { row ->
                row.source_id to row.covers_until?.let { day(it) }
            }
        // An account that another was merged into has the statements of both.
        val wanted = typed.mapTo(mutableSetOf()) { followEntityMerge(it.account_id, merges) }
        val accounts = wanted + merges.keys.filter { followEntityMerge(it, merges) in wanted }
        val covered =
            accounts
                .chunked(CHUNK)
                .flatMap { read.queriesQueries.coverageStatementsOfAccounts(it).awaitAsList() }
                .groupBy { followEntityMerge(it.account_id, merges) }
        typed
            .groupBy { it.id }
            .values
            .mapNotNull { rows ->
                rows.firstNotNullOfOrNull { row ->
                    val account = followEntityMerge(row.account_id, merges)
                    val date = LocalDate.parse(row.event_date)
                    val listed =
                        covered[account].orEmpty().any { statement ->
                            val last = LocalDate.parse(statement.last_date)
                            val until = reaches[statement.source_id]?.let { maxOf(it, last) } ?: last
                            date in LocalDate.parse(statement.first_date)..until &&
                                (lastRead[statement.source_id] ?: 0) > (row.typed_change ?: 0)
                        }
                    if (listed) NotListed(row.id, row.transaction_id, date, account) else null
                }
            }
    }

private fun day(millis: Long): LocalDate = Instant.fromEpochMilliseconds(millis).toLocalDateTime(TimeZone.UTC).date

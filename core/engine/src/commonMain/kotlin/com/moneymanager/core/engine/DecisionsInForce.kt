package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** Every decision about records and their lines still in force, the latest one for each fact. */
internal class DecisionsInForce(
    val amounts: Map<Long, Decided<BigDecimal>>,
    val chosen: Map<Long, Map<ChosenFact, Long>>,
    val records: Map<Long, RecordDecisions>,
)

internal suspend fun MoneyManagerDatabase.decisionsInForce(): DecisionsInForce {
    val queries = decisionsQueries
    val amounts =
        queries.amountsInForce().awaitAsList().associate { it.record_line_id to Decided(fromLedgerUnits(it.amount), it.decision_id) }
    val chosen =
        queries
            .useLinesInForce()
            .awaitAsList()
            .groupBy { it.record_line_id }
            .mapValues { [_, uses] -> uses.associate { ChosenFact.valueOf(it.fact) to it.decision_id } }
    val dates = queries.timestampsInForce().awaitAsList().associate { it.record_id to Decided(dateOf(it.timestamp), it.decision_id) }
    val descriptions = queries.descriptionsInForce().awaitAsList().associate { it.record_id to Decided(it.description, it.decision_id) }
    val same =
        queries
            .sameEventsInForce()
            .awaitAsList()
            .groupBy { it.record_id }
            .mapValues { [_, decided] -> decided.associate { it.other_record_id to Decided(it.same == 1L, it.decision_id) } }
    val voids = queries.voidsInForce().awaitAsList().associate { it.record_id to Decided(it.reason, it.decision_id) }
    val records =
        (dates.keys + descriptions.keys + same.keys + voids.keys).associateWith {
            RecordDecisions(dates[it], descriptions[it], same[it].orEmpty(), voids[it])
        }
    return DecisionsInForce(amounts, chosen, records)
}

/** A typed date is kept as the start of that day in UTC, so it reads back as the same day everywhere. */
internal fun timestampOf(date: LocalDate): Long = date.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()

internal fun dateOf(timestamp: Long): String =
    Instant
        .fromEpochMilliseconds(timestamp)
        .toLocalDateTime(TimeZone.UTC)
        .date
        .toString()

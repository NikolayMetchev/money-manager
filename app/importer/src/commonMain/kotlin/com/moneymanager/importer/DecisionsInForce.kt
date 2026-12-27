package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.observationmatcher.ChosenFact
import com.moneymanager.observationmatcher.Decided
import com.moneymanager.observationmatcher.Moment
import com.moneymanager.observationmatcher.RecordDecisions
import com.moneymanager.observationmatcher.Word
import com.moneymanager.observationmatcher.fromLedgerUnits
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** Every decision about records and their lines still in force, the latest one for each fact. */
internal data class DecisionsInForce(
    val amounts: Map<Long, Decided<BigDecimal>>,
    /** The account and the asset that a line is really about, by line. The account is as it is after merges. */
    val accounts: Map<Long, Decided<Long>>,
    val assets: Map<Long, Decided<Long>>,
    val chosen: Map<Long, Map<ChosenFact, Word>>,
    val records: Map<Long, RecordDecisions>,
    /** The lines that a person said are one side of an exchange. */
    val exchanged: Set<Long>,
)

internal suspend fun LedgerDatabase.decisionsInForce(): DecisionsInForce {
    val queries = read.decisionsQueries
    val amounts =
        queries.amountsInForce().awaitAsList().associate {
            it.record_line_id to Decided(fromLedgerUnits(it.amount), Word(it.decision_id, it.age))
        }
    val chosen =
        queries
            .useLinesInForce()
            .awaitAsList()
            .groupBy { it.record_line_id }
            .mapValues { [_, uses] -> uses.associate { ChosenFact.valueOf(it.fact) to Word(it.decision_id, it.age) } }
    val times =
        queries.timestampsInForce().awaitAsList().associate {
            val instant = if (it.date_only == 1L) null else Instant.fromEpochMilliseconds(it.timestamp)
            it.record_id to Decided(Moment(dateOf(it.timestamp), instant), Word(it.decision_id, it.age))
        }
    val descriptions =
        queries.descriptionsInForce().awaitAsList().associate { it.record_id to Decided(it.description, Word(it.decision_id, it.age)) }
    val same =
        queries
            .sameEventsInForce()
            .awaitAsList()
            .groupBy { it.record_id }
            .mapValues { [_, decided] -> decided.associate { it.other_record_id to Decided(it.same == 1L, Word(it.decision_id, it.age)) } }
    val voids = queries.voidsInForce().awaitAsList().associate { it.record_id to Decided(it.reason, Word(it.decision_id, it.age)) }
    val happened = queries.happenedInForce().awaitAsList().associate { it.record_id to Word(it.decision_id, it.age) }
    val unknown = queries.differencesUnknownInForce().awaitAsList().associate { it.record_id to it.decision_id }
    val merges =
        read.entitiesQueries
            .activeMerges()
            .awaitAsList()
            .associate { it.entity_id to it.into_entity_id }
    val accounts =
        read.reconciliationQueries
            .lineAccountsInForce()
            .awaitAsList()
            .associate { it.record_line_id to Decided(followEntityMerge(it.account_id, merges), Word(it.decision_id, it.age)) }
    val assets =
        queries
            .lineAssetsInForce()
            .awaitAsList()
            .associate { it.record_line_id to Decided(followEntityMerge(it.asset_id, merges), Word(it.decision_id, it.age)) }
    val records =
        (times.keys + descriptions.keys + same.keys + voids.keys + happened.keys + unknown.keys).associateWith {
            RecordDecisions(times[it], descriptions[it], same[it].orEmpty(), voids[it], happened[it], unknown[it])
        }
    val exchanged =
        queries
            .exchangesInForce()
            .awaitAsList()
            .map { it.record_line_id }
            .toSet()
    return DecisionsInForce(amounts, accounts, assets, chosen, records, exchanged)
}

internal fun dateOf(timestamp: Long): String =
    Instant
        .fromEpochMilliseconds(timestamp)
        .toLocalDateTime(TimeZone.UTC)
        .date
        .toString()

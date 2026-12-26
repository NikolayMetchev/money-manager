package com.moneymanager.core.queries

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.engine.AccountWorth
import com.moneymanager.core.engine.BalanceCheck
import com.moneymanager.core.engine.ComparisonReport
import com.moneymanager.core.engine.TotalCheck
import com.moneymanager.core.engine.accountWorth
import com.moneymanager.core.engine.checkAllBalances
import com.moneymanager.core.engine.checkAllTotals
import com.moneymanager.core.engine.checkBalances
import com.moneymanager.core.engine.checkTotals
import com.moneymanager.core.engine.compare
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** One amount of ours, as the rows of a break or of a comparison show it. */
data class CheckLeg(
    val id: Long,
    val transaction: Long,
    val asset: String,
    val amount: BigDecimal,
    val date: String,
    /** Null if only the date is known. */
    val time: Instant?,
    val description: String,
)

/** A record that states something about an account and doesn't count yet, so it can't be in a balance. */
data class UncountedRecord(
    val record: Long,
    val date: String,
    val description: String,
    val asset: String,
    val amount: BigDecimal,
)

/**
 * The Checks place: does it all agree with what others say? The working out is the engine's; accounts are named here as
 * legs name them.
 */
class CheckQueries(
    private val database: MoneyManagerDatabase,
) {
    suspend fun statementBalances(): List<BalanceCheck> = database.checkAllBalances()

    /** For an account's own page. */
    suspend fun statementBalances(account: Long): List<BalanceCheck> = database.checkBalances(account)

    /** The legs with these ids, in the order they are given: the check's own. */
    suspend fun legs(ids: List<Long>): List<CheckLeg> {
        val found =
            ids
                .chunked(IN_LIMIT)
                .flatMap { database.queriesQueries.checkLegs(it).awaitAsList() }
                .associateBy { it.id }
        return ids.mapNotNull { found[it] }.map {
            CheckLeg(
                it.id,
                it.transaction_id,
                it.asset,
                BigDecimal(it.amount),
                it.event_date,
                instantOf(it.timestamp, it.date_only),
                it.description,
            )
        }
    }

    /** [legs] without their descriptions: a break of thousands is added up before any of it is read out. */
    suspend fun legAmounts(ids: List<Long>): List<CheckLeg> {
        val found =
            ids
                .chunked(IN_LIMIT)
                .flatMap { database.queriesQueries.checkLegAmounts(it).awaitAsList() }
                .associateBy { it.id }
        return ids.mapNotNull { found[it] }.map {
            CheckLeg(it.id, it.transaction_id, it.asset, BigDecimal(it.amount), it.event_date, instantOf(it.timestamp, it.date_only), "")
        }
    }

    /** What [account] has that doesn't count yet. */
    suspend fun uncounted(account: Long): List<UncountedRecord> =
        database.accountPagesQueries
            .setAsideOfAccount(account)
            .awaitAsList()
            .map { UncountedRecord(it.record_id, it.event_date, it.description, it.asset, BigDecimal(it.amount)) }

    /** The source that a line was read from. Null if the line is gone. */
    suspend fun sourceOfLine(line: Long): Long? =
        database.ledgerQueries
            .lineById(line)
            .awaitAsOneOrNull()
            ?.source_id

    /** The records that count in a transaction. */
    suspend fun recordsOf(transaction: Long): List<Long> =
        database.ledgerQueries
            .transactionRecords(transaction)
            .awaitAsList()
            .map { it.id }

    /** The accounts of ours that no statement gives a balance for, by name. */
    suspend fun withoutStatements(checked: Set<Long>): List<AccountName> {
        val names =
            database.queriesQueries
                .allAccountNames()
                .awaitAsList()
                .associate { it.id to it.name }
        return (ownAccounts(database) - checked)
            .mapNotNull { id -> names[id]?.let { AccountName(AccountKey.Linked(id), it) } }
            .sortedBy { it.name.lowercase() }
    }

    /** The day of our first amount of [asset] there, the first day that we know of. */
    suspend fun firstDay(
        account: Long?,
        name: String,
        asset: String,
    ): String? =
        database.reconciliationQueries
            .countedLegs(account, name)
            .awaitAsList()
            .filter { it.asset == asset }
            .minOfOrNull { it.event_date }

    /** How many of our amounts came after [after], the newest statement balance: they can not be checked yet. */
    suspend fun unchecked(
        account: Long?,
        name: String,
        asset: String,
        after: Instant,
    ): Int =
        database.reconciliationQueries
            .countedLegs(account, name)
            .awaitAsList()
            .count {
                val time = instantOf(it.timestamp, it.date_only)
                it.asset == asset &&
                    (time?.let { at -> at > after } ?: (LocalDate.parse(it.event_date) > after.toLocalDateTime(TimeZone.UTC).date))
            }

    suspend fun worth(account: Long): List<AccountWorth> = database.accountWorth(account)

    suspend fun comparisons(): List<String> =
        database.reconciliationQueries
            .allComparisons()
            .awaitAsList()
            .map { it.name }

    suspend fun comparison(name: String): ComparisonReport = database.compare(name)

    /** When each of [decisions] was made. */
    suspend fun madeAt(decisions: Collection<Long>): Map<Long, Instant> =
        decisions
            .chunked(IN_LIMIT)
            .flatMap { database.queriesQueries.decisionTimes(it).awaitAsList() }
            .associate { it.id to Instant.parse(it.happened_at) }

    suspend fun totals(
        subject: String,
        figure: String,
    ): List<TotalCheck> = database.checkTotals(subject, figure)

    suspend fun allTotals(): List<TotalCheck> = database.checkAllTotals()
}

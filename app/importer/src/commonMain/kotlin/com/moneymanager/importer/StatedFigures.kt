package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.sql.read.decisions.StatedAccountFigures
import com.moneymanager.database.survivorOf
import com.moneymanager.database.writer.write
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.importengineapi.BalanceBreak
import com.moneymanager.importengineapi.BalanceCheck
import com.moneymanager.importengineapi.BalancePoint
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.observationmatcher.endOfDay
import com.moneymanager.observationmatcher.requireFitsLedger
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * Compares an account's stated balances with the sum of its legs (reconciliation.md, "Checking balances"). A leg is counted
 * at the time its record states the balance, else when it happened. One mistake is one break, not one for every balance
 * after it. A list that is all the account holds states every other asset it has to be zero.
 */
suspend fun LedgerDatabase.checkBalances(account: Long): List<BalanceCheck> {
    val target = survivorOf(account, activeMerges())
    return balanceChecks { it == target }
}

/** [checkBalances] of every account that states a balance, reading what they share once. */
suspend fun LedgerDatabase.checkAllBalances(): List<BalanceCheck> = balanceChecks { true }

private suspend fun LedgerDatabase.balanceChecks(wanted: (Long?) -> Boolean): List<BalanceCheck> {
    val all = statedFigures().mapNotNull { line -> line.balanceAt?.let { line to it } }.filter { wanted(it.first.accountId) }
    if (all.isEmpty()) return emptyList()
    val recordsOf =
        read.ledgerQueries
            .matchedRecords()
            .awaitAsList()
            .groupBy({ it.transaction_id }, { it.record_id })
    val complete =
        read.reconciliationQueries
            .allBalancesRecords()
            .awaitAsList()
            .toSet()
    return all
        .groupBy { AccountOf(it.first.accountId, it.first.account) }
        .entries
        .sortedWith(compareBy({ it.key.name }, { it.key.id }))
        .flatMap { [account, stated] -> checkAccount(account, stated, recordsOf, complete) }
}

private data class AccountOf(
    val id: Long?,
    val name: String,
)

private suspend fun LedgerDatabase.checkAccount(
    account: AccountOf,
    stated: List<Pair<StatedFigureLine, Instant>>,
    recordsOf: Map<Long, List<Long>>,
    complete: Set<Long>,
): List<BalanceCheck> {
    val legs = read.reconciliationQueries.countedLegs(account.id, account.name).awaitAsList()
    val balanceTimes = stated.groupBy({ it.first.recordId }, { it.second }).mapValues { [_, times] -> times.min() }
    val counted =
        legs.map { leg ->
            val balanceTime = recordsOf[leg.transaction_id].orEmpty().mapNotNull(balanceTimes::get).minOrNull()
            CountedLeg(
                leg.id,
                leg.asset,
                BigDecimal(leg.amount),
                balanceTime ?: happened(leg.event_date, leg.timestamp, leg.date_only),
            )
        }
    val points = stated.map { [line, time] -> StatedPoint(line.asset, time, line.id, line.decidedAmount) }
    val assets = (points.map { it.asset } + counted.map { it.asset }).distinct()
    val zeros =
        stated
            .filter { it.first.recordId in complete }
            .groupBy { it.first.recordId }
            .flatMap { [_, lines] ->
                val time = lines.minOf { it.second }
                val listedBy = lines.minOf { it.first.id }
                (assets - lines.map { it.first.asset }.toSet()).map { StatedPoint(it, time, null, BigDecimal.ZERO, listedBy) }
            }
    return assets.sorted().mapNotNull { asset ->
        val assetPoints = (points + zeros).filter { it.asset == asset }
        assetPoints.takeIf { it.isNotEmpty() }?.let { checkAsset(account, asset, it, counted.filter { leg -> leg.asset == asset }) }
    }
}

/** What an account is worth on a day, an opinion rather than money that moved, beside what its legs had paid in by then. */
data class StatedWorth(
    val line: Long,
    val time: Instant,
    val worth: BigDecimal,
    val paidIn: BigDecimal,
    /** If a person typed it, what `SourceChange.REMOVE` removes it by. */
    val typed: SourceKey? = null,
)

/** The newest worth of an account in an asset is shown, and the older ones are its history. */
data class AccountWorth(
    val accountId: Long,
    val account: String,
    val asset: String,
    val newest: StatedWorth,
    val history: List<StatedWorth>,
)

/**
 * What each asset of [account] is said to be worth. It is never added to a balance or a total (reconciliation.md, "What an
 * account is worth").
 */
suspend fun LedgerDatabase.accountWorth(account: Long): List<AccountWorth> {
    val target = survivorOf(account, activeMerges())
    val worths = statedFigures().filter { it.accountId == target }.mapNotNull { line -> line.worthAt?.let { line to it } }
    if (worths.isEmpty()) return emptyList()
    val name = worths.first().first.account
    val legs = read.reconciliationQueries.countedLegs(target, name).awaitAsList()
    return worths.groupBy { it.first.asset }.entries.sortedBy { it.key }.map { [asset, lines] ->
        val ordered =
            lines
                .map { [line, time] ->
                    val paidIn =
                        legs
                            .filter { it.asset == asset && happened(it.event_date, it.timestamp, it.date_only) <= time }
                            .fold(BigDecimal.ZERO) { sum, leg -> sum + BigDecimal(leg.amount) }
                    StatedWorth(line.id, time, line.decidedAmount, paidIn, line.typed)
                }.sortedWith(compareByDescending<StatedWorth> { it.time }.thenByDescending { it.line })
        AccountWorth(target, name, asset, ordered.first(), ordered.drop(1))
    }
}

/**
 * Says what an account is worth, as a person can of a house. It is a record of its own, from a source of kind PERSON, that
 * moves nothing. Returns the record.
 */
suspend fun LedgerDatabase.typeWorth(
    account: Long,
    asset: Long,
    amount: BigDecimal,
    worthAt: Instant,
    at: ChangeStamp,
): Long {
    requireFitsLedger(amount)
    return decide(at, emptyList()) { change ->
        val ledgerReads = read.ledgerQueries
        val ledgerWrites = write.ledgerQueries
        val source = newTypedSource(change, at)
        ledgerWrites.insertRecord(source, worthAt.toLocalDateTime(TimeZone.UTC).date.toString(), "Worth")
        val record = ledgerReads.lastId().awaitAsOne()
        write.matchingEvidenceQueries.saveInstant(record, worthAt.toString())
        val name = read.entitiesQueries.entityName(account).awaitAsOne()
        ledgerWrites.insertLine(record, source, 0, "STATED", name, read.assetsQueries.assetSymbol(asset).awaitAsOne(), amount.toString())
        val line = ledgerReads.lastId().awaitAsOne()
        write.reconciliationQueries.saveStatedWorth(line, worthAt.epochSeconds)
        write.assetsQueries.saveLineAssetRecord(line, typedRecord(source, asset, EntityKind.ASSET))
        write.entitiesQueries.saveLineAccountRecord(line, typedRecord(source, account, EntityKind.ACCOUNT))
        refreshAccountRecognition(change)
        refreshAssetRecognition(change)
        record
    }
}

private data class CountedLeg(
    val id: Long,
    val asset: String,
    val amount: BigDecimal,
    val time: Instant,
)

private data class StatedPoint(
    val asset: String,
    val time: Instant,
    val line: Long?,
    val amount: BigDecimal,
    val listedBy: Long? = null,
)

/** A stated line, with the amount a person corrected it to. */
private data class StatedFigureLine(
    val id: Long,
    val recordId: Long,
    val accountId: Long?,
    val typed: SourceKey?,
    val account: String,
    val asset: String,
    val decidedAmount: BigDecimal,
    val balanceAt: Instant?,
    val worthAt: Instant?,
)

private suspend fun LedgerDatabase.statedFigures(): List<StatedFigureLine> {
    val amounts = decisionsInForce().amounts
    val merges = activeMerges()
    return read.reconciliationQueries.statedAccountFigures().awaitAsList().map {
        it.withAmount(amounts[it.id]?.value, it.account_id?.let { account -> survivorOf(account, merges) })
    }
}

private fun StatedAccountFigures.withAmount(
    corrected: BigDecimal?,
    accountId: Long?,
) = StatedFigureLine(
    id,
    record_id,
    accountId,
    typed_source_id.takeIf { it != 0L }?.let(::typedSourceKey),
    account,
    asset,
    corrected ?: BigDecimal(amount),
    balance_at?.let(Instant::fromEpochSeconds),
    worth_at?.let(Instant::fromEpochSeconds),
)

/** Main's walk: one point per moment, a break wherever the difference changes. */
private fun checkAsset(
    account: AccountOf,
    asset: String,
    stated: List<StatedPoint>,
    legs: List<CountedLeg>,
): BalanceCheck {
    val counted = legs.sortedBy { it.time }
    val points = mutableListOf<BalancePoint>()
    val breaks = mutableListOf<BalanceBreak>()
    var running = BigDecimal.ZERO
    var index = 0
    for ([time, balances] in stated.groupBy { it.time }.entries.sortedBy { it.key }) {
        val start = index
        while (index < counted.size && counted[index].time <= time) running += counted[index++].amount
        val previous = points.lastOrNull()
        val keeps = previous?.let { before -> balances.lastOrNull { (it.amount - running).compareTo(before.difference) == 0 } }
        val chosen = keeps ?: balances.minBy { (it.amount - running).abs() }
        val point =
            BalancePoint(time, balances.mapNotNull { it.line }, chosen.amount, running, balances.firstNotNullOfOrNull { it.listedBy })
        if (previous != null) {
            val change = point.difference - previous.difference
            if (change.compareTo(BigDecimal.ZERO) !=
                0
            ) {
                breaks += BalanceBreak(previous, point, change, counted.subList(start, index).map { it.id })
            }
        }
        points += point
    }
    return BalanceCheck(account.id, account.name, asset, points, breaks)
}

/** When a leg happened: one with only a date counts at the end of its day. */
private fun happened(
    date: String,
    timestamp: Long,
    dateOnly: Long,
): Instant = if (dateOnly == 1L) endOfDay(date) else Instant.fromEpochMilliseconds(timestamp)

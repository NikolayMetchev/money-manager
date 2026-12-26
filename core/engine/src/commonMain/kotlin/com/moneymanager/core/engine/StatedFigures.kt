package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.db.sql.StatedAccountFigures
import com.moneymanager.core.db.survivorOf
import com.moneymanager.core.model.ChangeStamp
import com.moneymanager.core.model.SourceKey
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** One moment at which a source states an account's balance in an asset, and what our legs add up to then. */
data class BalancePoint(
    val time: Instant,
    /** The stated lines of this moment. Each of several rows of one second states one, and their order proves nothing. */
    val lines: List<Long>,
    /** The stated balance compared: the one that keeps the difference, else the nearest to ours. */
    val stated: BigDecimal,
    val ours: BigDecimal,
) {
    val difference: BigDecimal get() = stated - ours
}

/** Between [after] and [at], something is missing, extra or wrong: the difference changed by [change]. [legs] are ours in between. */
data class BalanceBreak(
    val after: BalancePoint,
    val at: BalancePoint,
    val change: BigDecimal,
    val legs: List<Long>,
)

data class BalanceCheck(
    /** Null for a balance of an account that isn't known. */
    val accountId: Long?,
    val account: String,
    val asset: String,
    val points: List<BalancePoint>,
    val breaks: List<BalanceBreak>,
) {
    /** What the account held before our first record: the first difference. It isn't an error. */
    val opening: BigDecimal? get() = points.firstOrNull()?.difference
}

/**
 * Compares an account's stated balances with the sum of its legs (reconciliation.md, "Checking balances"). A leg is counted
 * at the time its record states the balance, else when it happened. One mistake is one break, not one for every balance
 * after it. A list that is all the account holds states every other asset it has to be zero.
 */
suspend fun MoneyManagerDatabase.checkBalances(account: Long): List<BalanceCheck> {
    val target = survivorOf(account, activeMerges())
    return balanceChecks { it == target }
}

/** [checkBalances] of every account that states a balance, reading what they share once. */
suspend fun MoneyManagerDatabase.checkAllBalances(): List<BalanceCheck> = balanceChecks { true }

private suspend fun MoneyManagerDatabase.balanceChecks(wanted: (Long?) -> Boolean): List<BalanceCheck> {
    val all = statedFigures().mapNotNull { line -> line.balanceAt?.let { line to it } }.filter { wanted(it.first.accountId) }
    if (all.isEmpty()) return emptyList()
    val recordsOf = ledgerQueries.matchedRecords().awaitAsList().groupBy({ it.transaction_id }, { it.record_id })
    val complete = reconciliationQueries.allBalancesRecords().awaitAsList().toSet()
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

private suspend fun MoneyManagerDatabase.checkAccount(
    account: AccountOf,
    stated: List<Pair<StatedFigureLine, Instant>>,
    recordsOf: Map<Long, List<Long>>,
    complete: Set<Long>,
): List<BalanceCheck> {
    val legs = reconciliationQueries.countedLegs(account.id, account.name).awaitAsList()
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
                (assets - lines.map { it.first.asset }.toSet()).map { StatedPoint(it, time, null, BigDecimal.ZERO) }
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
    /** If a person typed it, what [SourceChange.REMOVE] removes it by. */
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
suspend fun MoneyManagerDatabase.accountWorth(account: Long): List<AccountWorth> {
    val target = survivorOf(account, activeMerges())
    val worths = statedFigures().filter { it.accountId == target }.mapNotNull { line -> line.worthAt?.let { line to it } }
    if (worths.isEmpty()) return emptyList()
    val name = worths.first().first.account
    val legs = reconciliationQueries.countedLegs(target, name).awaitAsList()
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
suspend fun MoneyManagerDatabase.typeWorth(
    account: Long,
    asset: Long,
    amount: BigDecimal,
    worthAt: Instant,
    at: ChangeStamp,
): Long {
    requireFitsLedger(amount)
    return decide(at, emptyList()) { change ->
        val ledger = ledgerQueries
        val source = newTypedSource(change, at)
        ledger.insertRecord(source, worthAt.toLocalDateTime(TimeZone.UTC).date.toString(), "Worth")
        val record = ledger.lastId().awaitAsOne()
        matchingEvidenceQueries.saveInstant(record, worthAt.toString())
        val name = entitiesQueries.entityName(account).awaitAsOne()
        ledger.insertLine(record, source, 0, "STATED", name, assetsQueries.assetSymbol(asset).awaitAsOne(), amount.toString())
        val line = ledger.lastId().awaitAsOne()
        reconciliationQueries.saveStatedWorth(line, worthAt.epochSeconds)
        assetsQueries.saveLineAssetRecord(line, typedRecord(source, asset, EntityKind.ASSET))
        entitiesQueries.saveLineAccountRecord(line, typedRecord(source, account, EntityKind.ACCOUNT))
        refreshAccountRecognition(change)
        refreshAssetRecognition(change)
        record
    }
}

/** One total that a document states, and what the same figure of the same subject adds up to over its period. */
data class TotalPoint(
    val line: Long,
    val record: Long,
    val from: Instant,
    val to: Instant,
    val stated: BigDecimal,
    val ours: BigDecimal,
) {
    val difference: BigDecimal get() = stated - ours
}

data class TotalCheck(
    val subject: String,
    val figure: String,
    val points: List<TotalPoint>,
    /**
     * Where a difference first appears or changes, among totals of one period start. A difference that stays is one problem,
     * and one that goes away is none.
     */
    val problems: List<TotalPoint>,
    /** Documents that state one figure for one period, and disagree: a P60 and the year's last payslip. */
    val disagreements: List<List<TotalPoint>>,
)

/**
 * Compares the totals stated for one figure of one subject with the figure's lines over each period (reconciliation.md,
 * "Checking totals"). A figure that no line has is added up from the totals stated for the shortest periods within.
 */
suspend fun MoneyManagerDatabase.checkTotals(
    subject: String,
    figure: String,
): TotalCheck {
    val amounts = decisionsInForce().amounts
    val totals =
        reconciliationQueries.statedTotals(subject, figure).awaitAsList().map {
            StatedTotal(
                it.record_line_id,
                it.record_id,
                Instant.fromEpochSeconds(it.from_timestamp),
                Instant.fromEpochSeconds(it.to_timestamp),
                amounts[it.record_line_id]?.value ?: BigDecimal(it.amount),
            )
        }
    val hasLines = reconciliationQueries.figureHasLines(subject, figure).awaitAsOne()
    val movements = if (hasLines) figureMovements(subject, figure) else emptyList()
    val points =
        totals.map { total ->
            val ours =
                if (hasLines) {
                    movements.filter { it.first in total.from..total.to }.fold(BigDecimal.ZERO) { sum, [_, amount] -> sum + amount }
                } else {
                    shortestWithin(total, totals).fold(BigDecimal.ZERO) { sum, part -> sum + part.amount }
                }
            TotalPoint(total.line, total.record, total.from, total.to, total.amount, ours)
        }
    val problems =
        points.groupBy { it.from }.values.flatMap { series ->
            // Documents of one period are each compared with the period before, not with each other.
            var previous = BigDecimal.ZERO
            series.groupBy { it.to }.entries.sortedBy { it.key }.flatMap { [_, same] ->
                val before = previous
                previous = same.last().difference
                same.filter { it.difference.compareTo(BigDecimal.ZERO) != 0 && it.difference.compareTo(before) != 0 }
            }
        }
    val disagreements =
        points
            .groupBy { it.from to it.to }
            .values
            .filter { same -> same.map { it.stated }.distinctBy { it.toLedgerUnits() }.size > 1 }
    return TotalCheck(subject, figure, points, problems, disagreements)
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
)

private data class StatedTotal(
    val line: Long,
    val record: Long,
    val from: Instant,
    val to: Instant,
    val amount: BigDecimal,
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

private suspend fun MoneyManagerDatabase.statedFigures(): List<StatedFigureLine> {
    val amounts = decisionsInForce().amounts
    val merges = activeMerges()
    return reconciliationQueries.statedAccountFigures().awaitAsList().map {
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
        val point = BalancePoint(time, balances.mapNotNull { it.line }, chosen.amount, running)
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

/** The figure's movements, each at the time it happened: its legs, and the parts of the lines that support a leg, once per leg. */
private suspend fun MoneyManagerDatabase.figureMovements(
    subject: String,
    figure: String,
): List<Pair<Instant, BigDecimal>> {
    val queries = reconciliationQueries
    val legs =
        queries.figureLegs(subject, figure).awaitAsList().map {
            (it.instant?.let(Instant::parse) ?: endOfDay(it.event_date)) to BigDecimal(it.amount)
        }
    val parts =
        queries
            .figureSubLines(subject, figure)
            .awaitAsList()
            .groupBy { it.leg_id }
            .values
            .flatMap { rows ->
                val line = rows.minOf { it.record_line_id }
                rows.filter { it.record_line_id == line }.map {
                    (it.instant?.let(Instant::parse) ?: endOfDay(it.event_date)) to fromLedgerUnits(it.amount)
                }
            }
    return legs + parts
}

/** The totals within [total]'s period that hold no shorter one, one for each period, so that they tile it. */
private fun shortestWithin(
    total: StatedTotal,
    totals: List<StatedTotal>,
): List<StatedTotal> {
    val within = totals.filter { it.from >= total.from && it.to <= total.to }.distinctBy { it.from to it.to }
    return within.filter { candidate ->
        within.none { other -> other !== candidate && other.from >= candidate.from && other.to <= candidate.to }
    }
}

/** When a leg happened: one with only a date counts at the end of its day. */
private fun happened(
    date: String,
    timestamp: Long,
    dateOnly: Long,
): Instant = if (dateOnly == 1L) endOfDay(date) else Instant.fromEpochMilliseconds(timestamp)

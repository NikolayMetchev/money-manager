package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.sql.read.ledger.ReportLegs
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.importengineapi.BalanceChange
import com.moneymanager.importengineapi.BalanceCheck
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.GoneAccount
import com.moneymanager.importengineapi.ImportReport
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.PaymentCounts
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importengineapi.ShownAmount
import com.moneymanager.importengineapi.ShownTransaction
import com.moneymanager.importengineapi.SourceReport
import com.moneymanager.importengineapi.Unbalanced
import com.moneymanager.importengineapi.Waiting
import com.moneymanager.observationmatcher.plain
import kotlin.time.Instant

/** What refuses a request whose sides would no longer agree. */
internal class DoesNotAddUp(
    val differences: List<Unbalanced>,
) : IllegalArgumentException(
        "The transaction would not add up: " +
            differences.joinToString(", and ") {
                val amount = it.amount.abs().plain()
                if (it.amount >
                    BigDecimal.ZERO
                ) {
                    "$amount ${it.asset} was received, and nobody gave it"
                } else {
                    "$amount ${it.asset} was given, and nobody received it"
                }
            },
    )

internal class MergeRefused(
    val transactions: List<Long>,
) : IllegalArgumentException("They met in transactions ${transactions.joinToString()}, so they can't be one")

internal data class BalanceKey(
    val account: Long?,
    val asset: Long?,
    /** What tells apart those with no id. */
    val unknownAccount: String,
    val unknownAsset: String,
)

internal class Balance(
    val name: String,
    val symbol: String,
    val amount: BigDecimal,
)

internal fun refusedReport(refused: IllegalArgumentException) =
    ImportReport(
        RequestStatus.REFUSED,
        problems = listOf(refused.message ?: "The request is not valid"),
        metIn = (refused as? MergeRefused)?.transactions.orEmpty(),
        unbalanced = (refused as? DoesNotAddUp)?.differences.orEmpty(),
    )

internal class Snapshot(
    val mark: String,
    val sources: Map<SourceKey, SourceState>,
    val transactions: Map<Long, ShownTransaction>,
    val payments: Payments,
    val waiting: Waiting,
    /** Empty when the request names no source, as no account is then asked about. */
    val checks: Map<Long, List<BalanceCheck>>,
    val accounts: Map<Long, String>,
    val assets: Map<Long, String>,
    val compared: Set<Long>,
    val balances: Map<BalanceKey, Balance>,
    /** The accounts that lists show. */
    val listed: Map<Long, String>,
)

internal class SourceState(
    val id: Long,
    val name: String,
    val records: Map<Long, String>,
    val unread: Int,
)

internal suspend fun LedgerDatabase.mark(): String =
    this.read.ledgerQueries
        .mark()
        .awaitAsOne()

internal fun ReportLegs.shown(): ShownAmount {
    val time = if (date_only == 1L) null else Instant.fromEpochMilliseconds(timestamp)
    return ShownAmount(account, asset, BigDecimal(amount), event_date, time)
}

internal const val TYPED_SOURCE_NAME = "Typed by you"

/** What a line and a record say, by which one that was changed is told. */
internal fun lineFingerprint(
    standing: String,
    account: String,
    asset: String,
    amount: String,
) = "$standing $account $asset $amount"

internal fun recordFingerprint(
    date: String,
    instant: String,
    description: String,
    lines: List<String>?,
) = "$date|$instant|$description|${lines.orEmpty().joinToString(";")}"

/** The sources that count, each with what its records say. */
internal suspend fun LedgerDatabase.sourceStates(withTyped: Boolean): Map<SourceKey, SourceState> {
    val queries = read.reportQueries
    val lines =
        queries
            .reportRecordLines()
            .awaitAsList()
            .groupBy({ it.record_id }, { lineFingerprint(it.standing, it.account, it.asset, it.amount) })
    val records = queries.reportRecords().awaitAsList().groupBy { it.source_id }

    fun fingerprints(source: Long) =
        records[source].orEmpty().associate { record ->
            record.id to recordFingerprint(record.event_date, record.instant, record.description, lines[record.id])
        }
    val read =
        queries.reportSources().awaitAsList().associate { source ->
            SourceKey(source.checksum) to
                SourceState(source.source_id, source.name, fingerprints(source.source_id), source.unread.toInt())
        }
    val typed =
        if (withTyped) {
            queries.reportTypedSources().awaitAsList().associate { source ->
                SourceKey("typed:$source") to SourceState(source, TYPED_SOURCE_NAME, fingerprints(source), 0)
            }
        } else {
            emptyMap()
        }
    return read + typed
}

/** [withTyped] also counts what a person typed, which is no file and is only asked for by a request that types. */
internal suspend fun LedgerDatabase.snapshot(
    withChecks: Boolean = false,
    withTyped: Boolean = false,
): Snapshot {
    val queries = read.reportQueries
    val sources = this.sourceStates(withTyped)
    val allLegs = queries.reportLegs().awaitAsList()
    val legs = allLegs.groupBy({ it.transaction_id }, { it.shown() })
    val transactionRows = queries.reportTransactions().awaitAsList()
    val voided = transactionRows.filter { it.voided }.map { it.id }.toSet()
    val balances =
        allLegs
            .filter { it.transaction_id !in voided }
            .groupBy {
                BalanceKey(
                    it.account_id,
                    it.asset_id,
                    if (it.account_id == null) it.account else "",
                    if (it.asset_id == null) it.asset else "",
                )
            }.mapValues { [_, rows] ->
                Balance(rows.first().account, rows.first().asset, rows.fold(BigDecimal.ZERO) { sum, leg -> sum + BigDecimal(leg.amount) })
            }
    val transactions =
        transactionRows.associate {
            it.id to ShownTransaction(it.event_date, it.description, it.voided, legs[it.id].orEmpty())
        }
    val entities = queries.reportEntities().awaitAsList()
    return Snapshot(
        this.mark(),
        sources,
        transactions,
        this.paymentsNow(allLegs),
        this.waitingNow(),
        if (withChecks) this.checkAllBalances().byAccount() else emptyMap(),
        entities.filter { it.kind == "ACCOUNT" }.associate { it.id to it.name },
        entities.filter { it.kind == "ASSET" }.associate { it.id to it.name },
        this.comparedRecords(),
        balances,
        listedEntities(EntityKind.ACCOUNT).toMap(),
    )
}

internal suspend fun LedgerDatabase.comparedRecords(): Set<Long> =
    comparisonStates().flatMapTo(mutableSetOf()) { state ->
        // A record a newer copy carries still counts, through the copy.
        state.visible.flatMap { state.lineage(it.id) }
    }

private fun List<BalanceCheck>.byAccount(): Map<Long, List<BalanceCheck>> =
    mapNotNull { check -> check.accountId?.let { it to check } }.groupBy({ it.first }, { it.second })

/** What each account holds of each asset that it didn't hold before, or no longer does. */
private fun balanceChanges(
    before: Snapshot,
    after: Snapshot,
): List<BalanceChange> =
    (before.balances.keys + after.balances.keys)
        .map { balance(it, before, after) }
        .filter { it.before.compareTo(it.after) != 0 }
        .sortedWith(BALANCE_ORDER)

/** What [account] holds of each asset it held or holds. */
internal fun accountBalances(
    account: Long,
    before: Snapshot,
    after: Snapshot,
): List<BalanceChange> =
    (before.balances.keys + after.balances.keys)
        .filter { it.account == account }
        .map { balance(it, before, after) }
        .sortedWith(BALANCE_ORDER)

private val BALANCE_ORDER: Comparator<BalanceChange> = compareBy({ it.name }, { it.account }, { it.symbol }, { it.asset })

private fun balance(
    key: BalanceKey,
    before: Snapshot,
    after: Snapshot,
): BalanceChange {
    val old = before.balances[key]
    val new = after.balances[key]
    val shown = checkNotNull(new ?: old)
    val name = key.account?.let { after.accounts[it] ?: before.accounts[it] } ?: shown.name
    val symbol = key.asset?.let { after.assets[it] ?: before.assets[it] } ?: shown.symbol
    return BalanceChange(key.account, name, key.asset, symbol, old?.amount ?: BigDecimal.ZERO, new?.amount ?: BigDecimal.ZERO)
}

internal suspend fun LedgerDatabase.report(
    status: RequestStatus,
    before: Snapshot,
    after: Snapshot,
    request: ImportRequest,
): ImportReport {
    // What was typed is no file, so it isn't counted as one.
    val changedSources = request.sourceChanges.keys.filterNot { it.isTyped }
    val named = request.files.map { it.batch.source } + request.downloads.map { it.batch.source } + changedSources
    val leftOut = request.leftOutRows()
    val unread = request.unreadRows()
    // What was typed counts where it differs: it is asked for by its own records, not as a file is. A snapshot only has it
    // when the request types.
    val typed =
        (before.sources.keys + after.sources.keys)
            .filter { it.isTyped && before.sources[it]?.records != after.sources[it]?.records }
    // A file that another takes the place of goes without being named.
    val involved = (named + typed + (before.sources.keys - after.sources.keys)).toSet()
    val counts = paymentCounts(involved, before, after)
    val sources =
        (before.sources.keys + after.sources.keys + named)
            .distinct()
            .mapNotNull { key -> sourceReport(key, before.sources[key], after.sources[key], key in named) }
            .map {
                it.copy(
                    payments = counts[it.source] ?: PaymentCounts(),
                    leftOut = leftOut[it.source].orEmpty(),
                    unread = unread[it.source].orEmpty(),
                )
            }
    val made = (after.transactions.keys - before.transactions.keys).sorted()
    val altered =
        after.transactions
            .filter { [id, shown] -> before.transactions[id]?.let { it != shown } == true }
            .keys
            .sorted()
    val removed = (before.transactions.keys - after.transactions.keys).sorted()
    val waiting = after.waiting
    val was = before.waiting
    // Sets, as thousands may be waiting and each is looked for among them all.
    val wasSetAside = was.setAside.toSet()
    val wasSuggested = was.matchSuggestions.toSet()
    val wasSuggestedAccounts = was.accountSuggestions.toSet()
    val wasForReview = was.decisionsForReview.toSet()
    return ImportReport(
        status = status,
        sources = sources,
        transactionsMade = made,
        transactionsChanged = altered,
        transactionsRemoved = removed,
        differences = differences(made + altered + removed, involved, before, after),
        paymentsInSeveral = paymentsInSeveral(made, named.toSet(), after),
        setAside = waiting.setAside - wasSetAside,
        matchSuggestions = waiting.matchSuggestions - wasSuggested,
        accountSuggestions = waiting.accountSuggestions - wasSuggestedAccounts,
        decisionsForReview = waiting.decisionsForReview - wasForReview,
        waiting =
            Waiting(
                waiting.setAside.filter { it in wasSetAside },
                waiting.matchSuggestions.filter { it in wasSuggested },
                waiting.accountSuggestions.filter { it in wasSuggestedAccounts },
                waiting.decisionsForReview.filter { it in wasForReview },
            ),
        statementAccounts = statementAccounts(involved, before, after),
        newAccounts = newAccounts(before, after),
        newAssets = (after.assets - before.assets.keys).values.sorted(),
        comparisonRecordsHidden =
            (before.compared - after.compared)
                .filter { record -> after.sources.values.any { record in it.records } }
                .sorted(),
        balanceChanges = balanceChanges(before, after),
        accountsGone =
            (before.listed - after.listed.keys)
                .map { [account, name] -> GoneAccount(account, name) }
                .sortedBy { it.account },
        changed = after.mark != before.mark,
    )
}

private fun sourceReport(
    key: SourceKey,
    before: SourceState?,
    after: SourceState?,
    named: Boolean,
): SourceReport? {
    val old = before?.records.orEmpty()
    val new = after?.records.orEmpty()
    val kept = old.keys intersect new.keys
    val changed = kept.count { old[it] != new[it] }
    val report =
        SourceReport(
            key,
            after?.name ?: before?.name ?: key.value,
            new = (new.keys - old.keys).size,
            changed = changed,
            gone = (old.keys - new.keys).size,
            same = kept.size - changed,
            unreadRows = after?.unread ?: 0,
        )
    val differs = report.new + report.changed + report.gone > 0 || before?.unread != after?.unread
    return report.takeIf { named || differs }
}

/** For a caller with nobody to show a refusal to: a refused or stale request is an error. */
fun ImportReport.requireSaved(): ImportReport =
    also { check(status == RequestStatus.SAVED) { "The request was not saved: ${problems.joinToString()}" } }

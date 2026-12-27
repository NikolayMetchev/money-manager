package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.sql.MoneyManagerDatabase
import com.moneymanager.database.sql.ReportLegs
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.Unread
import com.moneymanager.observationmatcher.plain
import kotlin.time.Instant

enum class RequestStatus {
    /** A preview that can be confirmed. */
    READY,

    /** Saved, as one change, or nothing to save. */
    SAVED,

    /** Something in the request is wrong, so none of it was saved. */
    REFUSED,

    /** The database changed after the preview: nothing was saved, and the request needs a fresh preview. */
    STALE,
}

/** What reading a request did to one source's records. Records of a removed source are gone. */
data class SourceReport(
    val source: SourceKey,
    val name: String,
    val new: Int,
    val changed: Int,
    val gone: Int,
    val same: Int,
    val unreadRows: Int,
    /** The same source counted by payment, which several records can be. */
    val payments: PaymentCounts = PaymentCounts(),
    /** The rows a rule left out, and why, as this request read them. */
    val leftOut: List<Unread> = emptyList(),
    /** The rows that couldn't be read, and why, as this request read them. */
    val unread: List<Unread> = emptyList(),
)

data class SetAsideRecord(
    val record: Long,
    val reason: String,
    /** The oldest record of the event, the same for all of its records. */
    val event: Long,
)

/** By how much an asset would not add up. Positive is more received than given. */
data class Unbalanced(
    val asset: String,
    val amount: BigDecimal,
)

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

/** One amount of a transaction, as it is shown. */
data class ShownAmount(
    val account: String,
    val asset: String,
    val amount: BigDecimal,
    val date: String,
    /** Null if only the date is known. */
    val time: Instant? = null,
)

/** A transaction as a report compares it. */
data class ShownTransaction(
    val date: String,
    val description: String,
    val voided: Boolean,
    val amounts: List<ShownAmount>,
)

/** How one transaction is different: [before] is null if it is made, and [after] if it goes. */
data class TransactionDifference(
    val transaction: Long,
    val before: ShownTransaction?,
    val after: ShownTransaction?,
    /** The request's sources that have it, or had it. None for what only an edit or a decision changed. */
    val causedBy: List<SourceKey> = emptyList(),
)

/**
 * All a screen or the command line needs, for a preview and a real save alike. A request that can't change a match, such as
 * a category, says only its status and whether it wrote anything.
 */
data class ImportReport(
    val status: RequestStatus,
    /** Why the request was refused. */
    val problems: List<String> = emptyList(),
    /** The transactions that two entities met in, if that is why a merge was refused. */
    val metIn: List<Long> = emptyList(),
    /** What the accounts that hold something else than before hold, of each asset. */
    val balanceChanges: List<BalanceChange> = emptyList(),
    /** Accounts that were listed and no longer are, as they are merged away or nothing is left of them. */
    val accountsGone: List<GoneAccount> = emptyList(),
    val sources: List<SourceReport> = emptyList(),
    val transactionsMade: List<Long> = emptyList(),
    val transactionsChanged: List<Long> = emptyList(),
    val transactionsRemoved: List<Long> = emptyList(),
    /** How each transaction that is made, changed or gone is different. */
    val differences: List<TransactionDifference> = emptyList(),
    /** By how much, if a request was refused for not adding up. */
    val unbalanced: List<Unbalanced> = emptyList(),
    /** The payments added that more than one of the request's sources has, so the sources add up to more than the whole. */
    val paymentsInSeveral: Int = 0,
    /** Records set aside, questions and lost decisions that this request caused. What was there before is in [waiting]. */
    val setAside: List<SetAsideRecord> = emptyList(),
    val matchSuggestions: List<MatchSuggestion> = emptyList(),
    val accountSuggestions: List<AccountSuggestion> = emptyList(),
    /** Decisions whose record or line is gone, waiting for a person. */
    val decisionsForReview: List<Long> = emptyList(),
    val waiting: Waiting = Waiting(),
    /** The accounts that a source of the request is a statement of, with their balances and checks. */
    val statementAccounts: List<AccountBalances> = emptyList(),
    /** An unexpected one is often a name or a code that wasn't recognised. */
    val newAccounts: List<NewAccount> = emptyList(),
    val newAssets: List<String> = emptyList(),
    /** Records of a comparison that a newer source of it now decides, and that no longer count. */
    val comparisonRecordsHidden: List<Long> = emptyList(),
    /** The keys of the typed records that the request saved, in its order, by which they are changed and removed. */
    val typedSources: List<SourceKey> = emptyList(),
    /** Whether anything was, or would be, written. */
    val changed: Boolean = false,
)

/** What one account holds of one asset, before and after. An [account] that isn't known has no id, and nor has such an [asset]. */
data class BalanceChange(
    val account: Long?,
    val name: String,
    val asset: Long?,
    val symbol: String,
    val before: BigDecimal,
    val after: BigDecimal,
)

data class GoneAccount(
    val account: Long,
    val name: String,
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

/** What confirming says when something was saved since the preview. */
fun staleReport() = ImportReport(RequestStatus.STALE, problems = listOf("The database changed after the preview"))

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

internal suspend fun MoneyManagerDatabase.mark(): String = this.ledgerQueries.mark().awaitAsOne()

internal fun ReportLegs.shown(): ShownAmount {
    val time = if (date_only == 1L) null else Instant.fromEpochMilliseconds(timestamp)
    return ShownAmount(account, asset, BigDecimal(amount), event_date, time)
}

/** The sources that count, each with what its records say. */
internal suspend fun MoneyManagerDatabase.sourceStates(withTyped: Boolean): Map<SourceKey, SourceState> {
    val queries = this.reportQueries
    val lines =
        queries.reportRecordLines().awaitAsList().groupBy({ it.record_id }, { "${it.standing} ${it.account} ${it.asset} ${it.amount}" })
    val records = queries.reportRecords().awaitAsList().groupBy { it.source_id }

    fun fingerprints(source: Long) =
        records[source].orEmpty().associate { record ->
            record.id to "${record.event_date}|${record.instant}|${record.description}|${lines[record.id].orEmpty().joinToString(";")}"
        }
    val read =
        queries.reportSources().awaitAsList().associate { source ->
            SourceKey(source.checksum) to
                SourceState(source.source_id, source.name, fingerprints(source.source_id), source.unread.toInt())
        }
    val typed =
        if (withTyped) {
            queries.reportTypedSources().awaitAsList().associate { source ->
                SourceKey("typed:$source") to SourceState(source, "Typed by you", fingerprints(source), 0)
            }
        } else {
            emptyMap()
        }
    return read + typed
}

/** [withTyped] also counts what a person typed, which is no file and is only asked for by a request that types. */
internal suspend fun MoneyManagerDatabase.snapshot(
    withChecks: Boolean = false,
    withTyped: Boolean = false,
): Snapshot {
    val queries = this.reportQueries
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

internal suspend fun MoneyManagerDatabase.comparedRecords(): Set<Long> =
    reconciliationQueries
        .allComparisons()
        .awaitAsList()
        .flatMap { comparison ->
            // A record a newer copy carries still counts, through the copy.
            comparisonState(comparison.id).let { state -> state.visible.flatMap { state.lineage(it.id) } }
        }.toSet()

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

internal suspend fun MoneyManagerDatabase.report(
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
    return ImportReport(
        status = status,
        sources = sources,
        transactionsMade = made,
        transactionsChanged = altered,
        transactionsRemoved = removed,
        differences = differences(made + altered + removed, involved, before, after),
        paymentsInSeveral = paymentsInSeveral(made, named.toSet(), after),
        setAside = waiting.setAside - was.setAside.toSet(),
        matchSuggestions = waiting.matchSuggestions - was.matchSuggestions.toSet(),
        accountSuggestions = waiting.accountSuggestions - was.accountSuggestions.toSet(),
        decisionsForReview = waiting.decisionsForReview - was.decisionsForReview.toSet(),
        waiting =
            Waiting(
                waiting.setAside.filter { it in was.setAside },
                waiting.matchSuggestions.filter { it in was.matchSuggestions },
                waiting.accountSuggestions.filter { it in was.accountSuggestions },
                waiting.decisionsForReview.filter { it in was.decisionsForReview },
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

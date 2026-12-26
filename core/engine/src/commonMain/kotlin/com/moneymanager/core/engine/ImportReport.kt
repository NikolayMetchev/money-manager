package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.model.SourceKey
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
    val setAside: List<SetAsideRecord> = emptyList(),
    val matchSuggestions: List<MatchSuggestion> = emptyList(),
    val accountSuggestions: List<AccountSuggestion> = emptyList(),
    /** Decisions whose record or line is gone, waiting for a person. */
    val decisionsForReview: List<Long> = emptyList(),
    /** An unexpected one is often a name or a code that wasn't recognised. */
    val newAccounts: List<String> = emptyList(),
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

internal fun staleReport() = ImportReport(RequestStatus.STALE, problems = listOf("The database changed after the preview"))

internal class Snapshot(
    val mark: String,
    val sources: Map<SourceKey, SourceState>,
    val transactions: Map<Long, ShownTransaction>,
    val accounts: Map<Long, String>,
    val assets: Map<Long, String>,
    val compared: Set<Long>,
    val balances: Map<BalanceKey, Balance>,
    /** The accounts that lists show. */
    val listed: Map<Long, String>,
)

internal class SourceState(
    val name: String,
    val records: Map<Long, String>,
    val unread: Int,
)

internal suspend fun MoneyManagerDatabase.mark(): String = this.ledgerQueries.mark().awaitAsOne()

internal suspend fun MoneyManagerDatabase.snapshot(): Snapshot {
    val queries = this.reportQueries
    val lines =
        queries.reportRecordLines().awaitAsList().groupBy({ it.record_id }, { "${it.standing} ${it.account} ${it.asset} ${it.amount}" })
    val records = queries.reportRecords().awaitAsList().groupBy { it.source_id }
    val sources =
        queries.reportSources().awaitAsList().associate { source ->
            val fingerprints =
                records[source.source_id].orEmpty().associate { record ->
                    record.id to "${record.event_date}|${record.description}|${lines[record.id].orEmpty().joinToString(";")}"
                }
            SourceKey(source.checksum) to SourceState(source.name, fingerprints, source.unread.toInt())
        }
    val allLegs = queries.reportLegs().awaitAsList()
    val legs =
        allLegs.groupBy({ it.transaction_id }, {
            val time = if (it.date_only == 1L) null else Instant.fromEpochMilliseconds(it.timestamp)
            ShownAmount(it.account, it.asset, BigDecimal(it.amount), it.event_date, time)
        })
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
        entities.filter { it.kind == "ACCOUNT" }.associate { it.id to it.name },
        entities.filter { it.kind == "ASSET" }.associate { it.id to it.name },
        this.reconciliationQueries
            .allComparisons()
            .awaitAsList()
            .flatMap { comparison ->
                // A record a newer copy carries still counts, through the copy.
                this.comparisonState(comparison.id).let { state -> state.visible.flatMap { state.lineage(it.id) } }
            }.toSet(),
        balances,
        listedEntities(EntityKind.ACCOUNT).toMap(),
    )
}

/** What each account holds of each asset that it didn't hold before, or no longer does. */
private fun balanceChanges(
    before: Snapshot,
    after: Snapshot,
): List<BalanceChange> =
    (before.balances.keys + after.balances.keys)
        .mapNotNull { key ->
            val old = before.balances[key]
            val new = after.balances[key]
            val was = old?.amount ?: BigDecimal.ZERO
            val now = new?.amount ?: BigDecimal.ZERO
            if (was.compareTo(now) == 0) return@mapNotNull null
            val shown = checkNotNull(new ?: old)
            val name = key.account?.let { after.accounts[it] ?: before.accounts[it] } ?: shown.name
            val symbol = key.asset?.let { after.assets[it] ?: before.assets[it] } ?: shown.symbol
            BalanceChange(key.account, name, key.asset, symbol, was, now)
        }.sortedWith(compareBy({ it.name }, { it.account }, { it.symbol }, { it.asset }))

internal suspend fun MoneyManagerDatabase.report(
    status: RequestStatus,
    before: Snapshot,
    after: Snapshot,
    request: ImportRequest,
): ImportReport {
    // What was typed is no file, so it isn't counted as one.
    val changed = request.sourceChanges.keys.filterNot { it.isTyped }
    val named = request.files.map { it.batch.source } + request.downloads.map { it.batch.source } + changed
    val suggestions = suggestions()
    val sources =
        (before.sources.keys + after.sources.keys + named)
            .distinct()
            .mapNotNull { key -> sourceReport(key, before.sources[key], after.sources[key], key in named) }
    val made = (after.transactions.keys - before.transactions.keys).sorted()
    val altered =
        after.transactions
            .filter { [id, shown] -> before.transactions[id]?.let { it != shown } == true }
            .keys
            .sorted()
    val removed = (before.transactions.keys - after.transactions.keys).sorted()
    return ImportReport(
        status = status,
        sources = sources,
        transactionsMade = made,
        transactionsChanged = altered,
        transactionsRemoved = removed,
        differences =
            (made + altered + removed).sorted().map { TransactionDifference(it, before.transactions[it], after.transactions[it]) },
        setAside =
            this.ledgerQueries
                .setAsideRecords()
                .awaitAsList()
                .map { SetAsideRecord(it.record_id, it.reason, it.event_record_id) },
        matchSuggestions = suggestions.matches,
        accountSuggestions = suggestions.accounts,
        decisionsForReview =
            this.decisionsQueries
                .decisionsForReview()
                .awaitAsList()
                .map { it.decision_id },
        newAccounts = (after.accounts - before.accounts.keys).values.sorted(),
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

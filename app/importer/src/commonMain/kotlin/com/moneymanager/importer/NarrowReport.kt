package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.sql.read.ledger.ReportLegs
import com.moneymanager.database.survivorOf
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.ImportReport
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importengineapi.ShownTransaction
import com.moneymanager.importengineapi.Waiting
import com.moneymanager.observationmatcher.plain

// The report of a change that brings no file or download: edits, decisions, or what a person typed. Only the transactions
// that it rewrites and those of what was typed can be different, so only those are read, before they are written and after,
// and what an account holds is read only where one of them moved it. It says what comparing the whole ledger would.

/** The transactions that a request rewrites, as each was before. */
internal class RewrittenTransactions {
    private val before = mutableMapOf<Long, StoredTransaction?>()

    val ids: Set<Long> get() = before.keys

    fun before(transaction: Long): StoredTransaction? = before[transaction]

    /** Called before the transaction is written or goes. */
    suspend fun remember(
        database: LedgerDatabase,
        transaction: Long,
    ) {
        if (transaction !in before) before[transaction] = database.storedTransaction(transaction)
    }

    fun made(transaction: Long) {
        if (transaction !in before) before[transaction] = null
    }
}

internal class StoredTransaction(
    val shown: ShownTransaction,
    val legs: List<ReportLegs>,
)

internal suspend fun LedgerDatabase.storedTransaction(transaction: Long): StoredTransaction? {
    val stored = read.reportQueries.reportTransaction(transaction).awaitAsOneOrNull() ?: return null
    val legs =
        read.reportQueries.reportTransactionLegs(transaction).awaitAsList().map {
            ReportLegs(
                it.transaction_id,
                it.account,
                it.asset,
                it.amount,
                it.event_date,
                it.timestamp,
                it.date_only,
                it.account_id,
                it.asset_id,
            )
        }
    return StoredTransaction(ShownTransaction(stored.event_date, stored.description, stored.voided, legs.map { it.shown() }), legs)
}

/** No file or download comes or goes, so only what the request reaches is worked out again. */
internal val ImportRequest.bringsNoImport: Boolean
    get() = files.isEmpty() && downloads.isEmpty() && sourceChanges.isEmpty() && folderLinks.isEmpty()

/**
 * Only what the request reaches is reported. A decision can type a record of its own, which with a typed record beside it
 * the report would have to count, so those two together are compared whole.
 */
private val ImportRequest.reportsNarrowly: Boolean
    get() = bringsNoImport && (typed.isEmpty() || decisions.isEmpty())

/** The typed sources that a request concerns, and which of them make each of their transactions. */
internal class TypedSources(
    val states: Map<SourceKey, SourceState>,
    val transactions: Map<Long, List<Long>>,
)

private suspend fun LedgerDatabase.typedSources(keys: Collection<SourceKey>): TypedSources {
    val states = mutableMapOf<SourceKey, SourceState>()
    val transactions = mutableMapOf<Long, MutableList<Long>>()
    for (key in keys) {
        val source = read.sourceLifecycleQueries.typedSource(key.value).awaitAsOneOrNull()
        val records = source?.let { typedFingerprints(it) }.orEmpty()
        if (source == null || records.isEmpty()) continue
        states[key] = SourceState(source, TYPED_SOURCE_NAME, records, 0)
        for (transaction in read.reportQueries.reportSourceTransactions(source).awaitAsList()) {
            transactions.getOrPut(transaction) { mutableListOf() }.add(source)
        }
    }
    return TypedSources(states, transactions)
}

private suspend fun LedgerDatabase.typedFingerprints(source: Long): Map<Long, String> {
    val lines =
        read.reportQueries
            .reportSourceRecordLines(source)
            .awaitAsList()
            .groupBy({ it.record_id }, { lineFingerprint(it.standing, it.account, it.asset, it.amount) })
    return read.reportQueries
        .reportSourceRecords(source)
        .awaitAsList()
        .associate { it.id to recordFingerprint(it.event_date, it.instant, it.description, lines[it.id]) }
}

/** What is read before a request, from which its report is then made. */
internal class ReportBasis(
    val mark: String,
    private val whole: Snapshot?,
    private val around: Surroundings?,
    private val typed: TypedSources?,
) {
    /** Filled as the transactions are written, if only they are reported. */
    val rewritten: RewrittenTransactions? = around?.let { RewrittenTransactions() }

    suspend fun report(
        database: LedgerDatabase,
        status: RequestStatus,
        request: ImportRequest,
        saved: List<SourceKey>,
    ): ImportReport {
        val compared = whole?.let { database.report(status, it, database.wholeSnapshot(request), request) }
        if (around == null || rewritten == null) return checkNotNull(compared)
        val narrowed = database.narrowReport(status, around, checkNotNull(typed), rewritten, request, saved)
        compared?.let { requireSame(narrowed, it) }
        return narrowed
    }
}

/** A request that can change no match is reported by its mark alone. */
internal suspend fun LedgerDatabase.reportBasis(
    request: ImportRequest,
    matching: Boolean,
): ReportBasis {
    val narrow = request.reportsNarrowly
    val whole = if (matching && (!narrow || NarrowWork.comparedWithWhole)) wholeSnapshot(request) else null
    val around = if (matching && narrow) surroundings() else null
    val typed = around?.let { typedSources(request.typed.mapNotNull { record -> record.key }) }
    return ReportBasis(whole?.mark ?: around?.mark ?: mark(), whole, around, typed)
}

/** Balances are only checked for the accounts of sources, and a request of edits alone has none. */
private suspend fun LedgerDatabase.wholeSnapshot(request: ImportRequest): Snapshot =
    snapshot(
        withChecks = request.files.isNotEmpty() || request.downloads.isNotEmpty() || request.sourceChanges.isNotEmpty(),
        withTyped = request.typed.isNotEmpty(),
    )

/** What a change can alter besides transactions, as it is at one moment. */
internal class Surroundings(
    val mark: String,
    val waiting: Waiting,
    val accounts: Map<Long, String>,
    val assets: Map<Long, String>,
    val compared: Set<Long>,
    val listed: Map<Long, String>,
)

internal suspend fun LedgerDatabase.surroundings(): Surroundings {
    val entities = read.reportQueries.reportEntities().awaitAsList()
    return Surroundings(
        mark(),
        waitingNow(),
        entities.filter { it.kind == "ACCOUNT" }.associate { it.id to it.name },
        entities.filter { it.kind == "ASSET" }.associate { it.id to it.name },
        comparedRecords(),
        listedEntities(EntityKind.ACCOUNT).toMap(),
    )
}

internal suspend fun LedgerDatabase.narrowReport(
    status: RequestStatus,
    before: Surroundings,
    typedBefore: TypedSources,
    rewritten: RewrittenTransactions,
    request: ImportRequest,
    saved: List<SourceKey>,
): ImportReport {
    val after = surroundings()
    val typedAfter = typedSources(saved)
    val now = rewritten.ids.mapNotNull { id -> storedTransaction(id)?.let { id to it } }.toMap()
    val was = rewritten.ids.mapNotNull { id -> rewritten.before(id)?.let { id to it } }.toMap()
    val balances = movedBalances(was.values, now.values)
    // Those of what was typed that weren't rewritten are the same before and after, and are counted among its payments.
    val asTheyWere =
        (typedBefore.transactions.keys + typedAfter.transactions.keys - rewritten.ids)
            .mapNotNull { id -> storedTransaction(id)?.let { id to it } }
            .toMap()
    val newAccounts = after.accounts.keys - before.accounts.keys
    // No file or download comes or goes, so they are the same before and after, and only asked for by what names one.
    val withTyped = request.typed.isNotEmpty()
    val sources =
        when {
            (before.compared - after.compared).isNotEmpty() -> sourceStates(withTyped)
            newAccounts.isNotEmpty() -> sourceStates(withTyped).mapValues { it.value.withoutRecords() }
            else -> emptyMap()
        }
    val added = typedAfter.states.keys - typedBefore.states.keys
    val named = newAccountPayments(newAccounts)
    return report(
        status,
        before.snapshot(
            sources - added + typedBefore.states,
            was + asTheyWere,
            balances.before,
            Payments(emptyMap(), typedBefore.transactions, emptyList()),
        ),
        after.snapshot(
            sources + typedAfter.states,
            now + asTheyWere,
            balances.after,
            Payments(named.accountsIn, typedAfter.transactions, named.accounts),
        ),
        request,
    )
}

private fun SourceState.withoutRecords() = SourceState(id, name, emptyMap(), unread)

private fun Surroundings.snapshot(
    sources: Map<SourceKey, SourceState>,
    transactions: Map<Long, StoredTransaction>,
    balances: Map<BalanceKey, Balance>,
    payments: Payments,
) = Snapshot(
    mark,
    sources,
    transactions.mapValues { it.value.shown },
    payments,
    waiting,
    emptyMap(),
    accounts,
    assets,
    compared,
    balances,
    listed,
)

/** Which sources name the accounts that are new, and how many payments each has: only asked of those. */
private suspend fun LedgerDatabase.newAccountPayments(accounts: Set<Long>): Payments {
    if (accounts.isEmpty()) return Payments(emptyMap(), emptyMap(), emptyList())
    val merges = activeMerges()
    val accountsIn = mutableMapOf<Long, MutableList<Long>>()
    for (account in accounts) {
        for (transaction in read.entitiesQueries.accountTransactions(listOf(account)).awaitAsList()) {
            accountsIn.getOrPut(transaction) { mutableListOf() }.add(account)
        }
    }
    val named =
        read.reportQueries
            .reportAccountSources()
            .awaitAsList()
            .map { AccountSource(survivorOf(it.account_id, merges), it.source_id, it.statement) }
    return Payments(accountsIn, emptyMap(), named)
}

private class MovedBalances(
    val before: Map<BalanceKey, Balance>,
    val after: Map<BalanceKey, Balance>,
)

private fun ReportLegs.balanceKey() =
    BalanceKey(account_id, asset_id, if (account_id == null) account else "", if (asset_id == null) asset else "")

/** What was and is held of each asset by each account that the rewritten transactions changed the holding of. */
private suspend fun LedgerDatabase.movedBalances(
    before: Collection<StoredTransaction>,
    after: Collection<StoredTransaction>,
): MovedBalances {
    val moved = mutableMapOf<BalanceKey, BigDecimal>()
    val named = mutableMapOf<BalanceKey, ReportLegs>()

    fun count(
        transactions: Collection<StoredTransaction>,
        sign: (BigDecimal) -> BigDecimal,
    ) {
        for (transaction in transactions.filterNot { it.shown.voided }) {
            for (leg in transaction.legs) {
                val key = leg.balanceKey()
                named[key] = leg
                moved[key] = (moved[key] ?: BigDecimal.ZERO) + sign(BigDecimal(leg.amount))
            }
        }
    }
    count(before) { -it }
    count(after) { it }
    val changed = moved.filterValues { it.compareTo(BigDecimal.ZERO) != 0 }
    val held = held(changed.keys)
    val now = changed.keys.associateWith { key -> held[key] ?: BigDecimal.ZERO }

    fun balances(amount: (BalanceKey) -> BigDecimal) =
        changed.keys.associateWith { key ->
            val leg = named.getValue(key)
            Balance(leg.account, leg.asset, amount(key))
        }
    return MovedBalances(balances { now.getValue(it) - changed.getValue(it) }, balances(now::getValue))
}

private suspend fun LedgerDatabase.held(keys: Set<BalanceKey>): Map<BalanceKey, BigDecimal> {
    val held = mutableMapOf<BalanceKey, BigDecimal>()

    fun add(
        key: BalanceKey,
        amount: String,
    ) {
        if (key in keys) held[key] = (held[key] ?: BigDecimal.ZERO) + BigDecimal(amount)
    }
    for (account in keys.mapNotNull { it.account }.distinct()) {
        for (leg in read.reportQueries.reportAccountLegs(account).awaitAsList()) {
            add(BalanceKey(account, leg.asset_id, "", if (leg.asset_id == null) leg.asset else ""), leg.amount)
        }
    }
    if (keys.any { it.account == null }) {
        for (leg in read.reportQueries.reportUnlinkedLegs().awaitAsList()) {
            add(BalanceKey(null, leg.asset_id, leg.account, if (leg.asset_id == null) leg.asset else ""), leg.amount)
        }
    }
    return held
}

/** For tests: everything that is worked out only where a change reaches is also worked out whole, and must be the same. */
internal object NarrowWork {
    var comparedWithWhole = false
}

internal fun requireSame(
    narrowed: ImportReport,
    whole: ImportReport,
) {
    // Sums of the same amounts can be written with more or fewer decimals.
    fun ImportReport.compared() =
        copy(balanceChanges = balanceChanges.map { it.copy(before = BigDecimal(it.before.plain()), after = BigDecimal(it.after.plain())) })
    check(narrowed.compared() == whole.compared()) { "The narrow report differs: $narrowed instead of $whole" }
}

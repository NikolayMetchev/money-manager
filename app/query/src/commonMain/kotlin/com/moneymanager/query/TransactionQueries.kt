package com.moneymanager.query

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.repository.repositories
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.domain.model.accounts.AccountName
import com.moneymanager.domain.model.accounts.Amount
import com.moneymanager.domain.model.accounts.AssetKey
import com.moneymanager.domain.model.accounts.AssetName
import com.moneymanager.domain.model.accounts.accountKey
import com.moneymanager.domain.model.accounts.assetKey
import com.moneymanager.observationmatcher.fromLedgerUnits
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlin.time.Instant

/** A category and all below it, or what has none. */
sealed interface CategoryFilter {
    data class Of(
        val category: Long,
    ) : CategoryFilter

    data object None : CategoryFilter
}

/** A detail by its name, whose value has [value] in it, whatever the case. An empty [value] is any value. */
data class AttributeFilter(
    val name: String,
    val value: String = "",
)

/**
 * Which transactions a list holds. Dates include both ends. With an account, the asset is that of the account's amounts.
 * All that is set has to fit.
 */
data class TransactionFilter(
    val account: AccountKey? = null,
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val asset: AssetKey? = null,
    /** Those that touch an account of one of these people, or everyone's if it is empty. */
    val people: Set<Long> = emptySet(),
    /** In the description, what a record calls it, the name of an account or the value of a detail. */
    val text: String = "",
    /** Amounts are without a sign, and one of the transaction's amounts has to fit both. */
    val atLeast: BigDecimal? = null,
    val atMost: BigDecimal? = null,
    val source: Long? = null,
    val category: CategoryFilter? = null,
    val attribute: AttributeFilter? = null,
    /** Only what isn't counted yet, which has no transaction: see [notCounted]. */
    val notCounted: Boolean = false,
) {
    /** Whether the index alone doesn't answer it: each part of the list is then narrowed, and may stop early. */
    val narrows: Boolean
        get() =
            people.isNotEmpty() || text.isNotBlank() || atLeast != null || atMost != null || source != null ||
                category != null || attribute != null
}

private const val CURSOR_PARTS = 3

/** A place in the list, newest first. Its [encode]d form means nothing to a caller. */
data class TransactionPosition(
    val date: String,
    /** Orders a day, in milliseconds. With one account listed, this and [date] are of its earliest amount. */
    val time: Long,
    val id: Long,
) {
    fun encode(): String = "$date.$time.$id"

    companion object {
        /** @throws IllegalArgumentException if [value] isn't what [encode] produced */
        fun decode(value: String): TransactionPosition {
            val parts = value.split('.')
            val time = parts.getOrNull(1)?.toLongOrNull()
            val id = parts.getOrNull(2)?.toLongOrNull()
            require(parts.size == CURSOR_PARTS && time != null && id != null) { "Not a transactions cursor: '$value'" }
            return TransactionPosition(parseDate(parts[0]).toString(), time, id)
        }
    }
}

/** @throws IllegalArgumentException if [value] isn't a date as `YYYY-MM-DD` */
fun parseDate(value: String): LocalDate =
    requireNotNull(runCatching { LocalDate.parse(value.trim()) }.getOrNull()) { "'$value' isn't a date (YYYY-MM-DD)" }

/** Which part of the list is wanted. */
sealed interface PageAnchor {
    data object Newest : PageAnchor

    /** The rows after [position], towards the oldest. */
    data class Older(
        val position: TransactionPosition,
    ) : PageAnchor

    /** The rows before [position], towards the newest, still listed newest first. */
    data class Newer(
        val position: TransactionPosition,
    ) : PageAnchor

    /** Rows around one transaction. */
    data class At(
        val transaction: Long,
    ) : PageAnchor
}

data class TransactionRow(
    val id: Long,
    val date: String,
    /** Null if only the date is known. */
    val time: Instant?,
    val description: String,
    /** Why it didn't happen. It is listed and never counted. */
    val voidReason: String?,
    /** When one account is listed, its own amounts come first. */
    val legs: List<LegLine>,
    val category: CategoryName? = null,
    /** It refunds a purchase. */
    val refund: Boolean = false,
    /** What our own accounts gained or lost in each asset, leaving out what only moved between them. */
    val changes: List<Amount> = emptyList(),
    /** Our own accounts gained one asset and lost another. */
    val exchange: Boolean = false,
    /** Where it stands in the list it was read for, from where a part can go on either way. */
    val position: TransactionPosition? = null,
)

data class TransactionPage(
    val rows: List<TransactionRow>,
    /** Where the older rows start, or null when there are none. */
    val older: TransactionPosition?,
    /** Where the newer rows start, or null when there are none. */
    val newer: TransactionPosition?,
    /**
     * Set when a narrowed list stopped looking before it had its rows: the date it has looked to. [older] or [newer]
     * goes on from there.
     */
    val lookedTo: String? = null,
)

/** The Transactions place, and an account's transactions with the balance after each. */
class TransactionQueries(
    val database: LedgerDatabase,
) {
    suspend fun recordTransaction(record: Long): Long? =
        database.read.ledgerQueries
            .recordTransaction(record)
            .awaitAsOneOrNull()

    suspend fun recordDescriptions(ids: Collection<Long>): List<RecordDescription> =
        database.read.queriesQueries
            .recordDescriptions(ids)
            .awaitAsList()
            .map { RecordDescription(it.transaction_id, it.description) }

    /**
     * Up to [limit] rows that fit [filter].
     *
     * @throws IllegalArgumentException if [anchor] is at a transaction that the filter doesn't keep
     */
    suspend fun page(
        filter: TransactionFilter = TransactionFilter(),
        limit: Int,
        anchor: PageAnchor = PageAnchor.Newest,
    ): TransactionPage {
        require(limit in 1..IN_LIMIT) { "A page holds between 1 and $IN_LIMIT rows, not $limit" }
        require(filter.account !is AccountKey.Comparison) { "A comparison's account has no transactions of ours" }
        // What isn't counted has no transaction, so it is in no page of them.
        if (filter.notCounted) return TransactionPage(emptyList(), older = null, newer = null)
        return database.transactionWithResult {
            val matching = TransactionMatching.of(database, filter)
            when (anchor) {
                PageAnchor.Newest -> {
                    val down = scan(filter, matching, NEWEST, limit, older = true)
                    TransactionPage(rows(filter, down.found), older = down.next, newer = null, down.lookedTo)
                }

                is PageAnchor.Older -> {
                    val down = scan(filter, matching, anchor.position, limit, older = true)
                    val first = down.found.firstOrNull() ?: anchor.position.previous()
                    val newer = first.takeIf { newer(filter, it, 1).isNotEmpty() }
                    TransactionPage(rows(filter, down.found), down.next, newer, down.lookedTo)
                }

                is PageAnchor.Newer -> {
                    val up = scan(filter, matching, anchor.position, limit, older = false)
                    val found = up.found.asReversed()
                    val last = found.lastOrNull() ?: anchor.position.next()
                    val older = last.takeIf { older(filter, it, 1).isNotEmpty() }
                    TransactionPage(rows(filter, found), older, up.next, up.lookedTo)
                }

                is PageAnchor.At -> {
                    around(filter, matching, anchor.transaction, limit)
                }
            }
        }
    }

    private suspend fun around(
        filter: TransactionFilter,
        matching: TransactionMatching?,
        transaction: Long,
        limit: Int,
    ): TransactionPage {
        val target = positionOf(filter, transaction)
        val down = scan(filter, matching, target.next(), limit, older = true)
        require(down.found.firstOrNull() == target) { "Transaction $transaction isn't in this list" }
        val up = scan(filter, matching, target, limit, older = false)
        val above = minOf(up.found.size, maxOf(limit / 2, limit - down.found.size))
        val below = minOf(down.found.size, limit - above)
        val found = up.found.take(above).asReversed() + down.found.take(below)
        return TransactionPage(
            rows(filter, found),
            older = if (below < down.found.size) found.last() else down.next,
            newer = if (above < up.found.size) found.first() else up.next,
            lookedTo = down.lookedTo,
        )
    }

    private class Scan(
        /** Nearest to where it started first. */
        val found: List<TransactionPosition>,
        /** Where to go on, or null at the end of the list. */
        val next: TransactionPosition?,
        val lookedTo: String? = null,
    )

    /**
     * Up to [limit] transactions from [start] that [matching] keeps. A narrowed list is read a batch at a time, and after
     * [MOST_LOOKED_AT] of them says how far it got, so that no part takes long whatever is asked for.
     */
    private suspend fun scan(
        filter: TransactionFilter,
        matching: TransactionMatching?,
        start: TransactionPosition,
        limit: Int,
        older: Boolean,
    ): Scan {
        suspend fun read(
            from: TransactionPosition,
            size: Int,
        ) = if (older) older(filter, from, size) else newer(filter, from, size)

        val found = mutableListOf<TransactionPosition>()
        var position = start
        var looked = 0
        val batch = if (matching == null) limit else IN_LIMIT
        while (true) {
            val read = read(position, batch)
            val kept = matching?.keep(read) ?: read
            found += kept.take(limit - found.size)
            if (found.size == limit) return Scan(found, found.last().takeIf { read(it, 1).isNotEmpty() })
            if (read.size < batch) return Scan(found, null)
            position = read.last()
            looked += read.size
            if (looked >= MOST_LOOKED_AT) {
                return Scan(found, position.takeIf { read(it, 1).isNotEmpty() }, position.date)
            }
        }
    }

    /** The rows of these transactions, newest first, whatever a filter would keep. Those that are gone are left out. */
    suspend fun rowsOf(transactions: Collection<Long>): List<TransactionRow> =
        database.transactionWithResult {
            val positions =
                transactions
                    .chunked(IN_LIMIT)
                    .flatMap {
                        database.read.queriesQueries
                            .transactionsByIds(it)
                            .awaitAsList()
                    }.map { TransactionPosition(it.event_date, it.timestamp, it.id) }
                    .sortedWith(
                        compareByDescending<TransactionPosition> { it.date }.thenByDescending { it.time }.thenByDescending { it.id },
                    )
            positions.chunked(IN_LIMIT).flatMap { rows(TransactionFilter(), it) }
        }

    private suspend fun positionOf(
        filter: TransactionFilter,
        transaction: Long,
    ): TransactionPosition {
        val stored =
            database.read.queriesQueries
                .transactionsByIds(listOf(transaction))
                .awaitAsList()
                .singleOrNull()
        requireNotNull(stored) { "No transaction $transaction" }
        val account = filter.account ?: return TransactionPosition(stored.event_date, stored.timestamp, transaction)
        val own =
            legLines(database, listOf(transaction))[transaction]
                .orEmpty()
                .filter { it.account.key == account && (filter.asset == null || it.asset.key == filter.asset) }
        require(own.isNotEmpty()) { "Transaction $transaction isn't in this list" }
        val time = own.minOf { it.time?.toEpochMilliseconds() ?: startOfDay(it.date) }
        return TransactionPosition(own.minOf { it.date }, time, transaction)
    }

    // Positions are exclusive, so these move one past a row to include it.
    private fun TransactionPosition.next() = copy(id = id + 1)

    private fun TransactionPosition.previous() = copy(id = id - 1)

    internal suspend fun older(
        filter: TransactionFilter,
        position: TransactionPosition,
        limit: Int,
    ): List<TransactionPosition> {
        val to = filter.to?.toString()
        val start = if (to != null && to < position.date) TransactionPosition(to, Long.MAX_VALUE, Long.MAX_VALUE) else position
        val from = filter.from?.toString().orEmpty()
        val asset = filter.asset.sqlKey()
        val size = limit.toLong()
        val queries = database.read.queriesQueries
        return when (val account = filter.account) {
            is AccountKey.Linked -> {
                queries
                    .accountPageOlder(account.id, asset, from, start.date, start.time, start.id, size)
                    .awaitAsList()
                    .map { TransactionPosition(it.event_date, it.timestamp, it.id) }
            }

            is AccountKey.Named -> {
                queries
                    .unlinkedPageOlder(account.name, asset, from, start.date, start.time, start.id, size)
                    .awaitAsList()
                    .map { TransactionPosition(it.event_date, it.timestamp, it.id) }
            }

            else -> {
                queries
                    .pageOlder(from, start.date, start.time, start.id, asset, size)
                    .awaitAsList()
                    .map { TransactionPosition(it.event_date, it.timestamp, it.id) }
            }
        }
    }

    /** Oldest first. */
    private suspend fun newer(
        filter: TransactionFilter,
        position: TransactionPosition,
        limit: Int,
    ): List<TransactionPosition> {
        val from = filter.from?.toString()
        val start = if (from != null && from > position.date) TransactionPosition(from, Long.MIN_VALUE, Long.MIN_VALUE) else position
        val to = filter.to?.toString() ?: NEWEST.date
        val asset = filter.asset.sqlKey()
        val size = limit.toLong()
        val queries = database.read.queriesQueries
        return when (val account = filter.account) {
            is AccountKey.Linked -> {
                queries
                    .accountPageNewer(account.id, asset, to, start.date, start.time, start.id, size)
                    .awaitAsList()
                    .map { TransactionPosition(it.event_date, it.timestamp, it.id) }
            }

            is AccountKey.Named -> {
                queries
                    .unlinkedPageNewer(account.name, asset, to, start.date, start.time, start.id, size)
                    .awaitAsList()
                    .map { TransactionPosition(it.event_date, it.timestamp, it.id) }
            }

            else -> {
                queries
                    .pageNewer(to, start.date, start.time, start.id, asset, size)
                    .awaitAsList()
                    .map { TransactionPosition(it.event_date, it.timestamp, it.id) }
            }
        }
    }

    private suspend fun positions(ids: List<Long>): List<TransactionPosition> {
        val stored =
            database.read.queriesQueries
                .transactionsByIds(ids)
                .awaitAsList()
                .associateBy { it.id }
        return ids.map { TransactionPosition(stored.getValue(it).event_date, stored.getValue(it).timestamp, it) }
    }

    /** The rows at [positions], which are newest first. */
    private suspend fun rows(
        filter: TransactionFilter,
        positions: List<TransactionPosition>,
    ): List<TransactionRow> {
        if (positions.isEmpty()) return emptyList()
        val ids = positions.map { it.id }
        val stored =
            database.read.queriesQueries
                .transactionsByIds(ids)
                .awaitAsList()
                .associateBy { it.id }
        val charges =
            chargedOn(
                database.read.ledgerQueries
                    .chargingLineItems(ids)
                    .awaitAsList()
                    .map { LineItem(it.id, it.record_id, it.leg_id, it.is_fee, it.item) },
            )
        val legs =
            legLines(database, ids).mapValues { [_, lines] -> lines.map { it.copy(chargedOn = charges[it.id]) } }
        val labels = RowLabels.of(database, ids, legs, filter.people)
        // Rows that are left out would be missing from a running balance, so a narrowed list has none.
        val account = filter.account.takeUnless { filter.narrows }
        val balances = mutableMapOf<AssetKey, BigDecimal>()
        if (account != null) {
            val oldest = positions.last()
            for ([asset, amount] in legsBefore(account, filter.asset, oldest)) {
                balances[asset] =
                    (balances[asset] ?: BigDecimal.ZERO) + amount
            }
        }
        return positions
            .asReversed()
            .map { position ->
                val transaction = stored.getValue(position.id)
                val void = transaction.void_reason.ifEmpty { null }
                val [own, others] = legs[position.id].orEmpty().partition { it.account.key == filter.account }
                val running =
                    own.sortedWith(compareBy({ it.date }, { it.time ?: Instant.DISTANT_PAST }, { it.id })).map { leg ->
                        if (account == null) return@map leg
                        // A list of one asset skips the rows that move the others, so it can't say what those hold.
                        if (filter.asset != null && leg.asset.key != filter.asset) {
                            leg
                        } else {
                            val before = balances[leg.asset.key] ?: BigDecimal.ZERO
                            val after = if (void == null) before + leg.amount else before
                            balances[leg.asset.key] = after
                            leg.copy(balanceAfter = after)
                        }
                    }
                TransactionRow(
                    position.id,
                    transaction.event_date,
                    instantOf(transaction.timestamp, transaction.date_only),
                    transaction.description,
                    void,
                    running + others,
                    labels.categories[position.id],
                    position.id in labels.refunds,
                    labels.changes(legs[position.id].orEmpty()),
                    labels.isExchange(legs[position.id].orEmpty()),
                    position,
                )
            }.asReversed()
    }

    /**
     * The account's counted amounts in the transactions older than [position], placed as the pages place them: by the
     * earliest of their amounts, in [asset] if the list is of one.
     */
    private suspend fun legsBefore(
        account: AccountKey,
        asset: AssetKey?,
        position: TransactionPosition,
    ): List<Pair<AssetKey, BigDecimal>> {
        val queries = database.read.queriesQueries
        val legs =
            when (account) {
                is AccountKey.Linked -> {
                    queries.accountCountedLegs(account.id).awaitAsList().map {
                        CountedLeg(it.transaction_id, assetKey(it.asset_id, it.asset), it.amount, it.event_date, it.timestamp)
                    }
                }

                is AccountKey.Named -> {
                    queries.unlinkedCountedLegs(account.name).awaitAsList().map {
                        CountedLeg(it.transaction_id, assetKey(it.asset_id, it.asset), it.amount, it.event_date, it.timestamp)
                    }
                }

                is AccountKey.Comparison -> {
                    emptyList()
                }
            }
        return legs
            .filter { asset == null || it.asset == asset }
            .groupBy { it.transaction }
            .values
            .filter { own ->
                val at = TransactionPosition(own.minOf { it.date }, own.minOf { it.time }, own.first().transaction)
                compareValuesBy(at, position, { it.date }, { it.time }, { it.id }) < 0
            }.flatten()
            .map { it.asset to BigDecimal(it.amount) }
    }

    /** Up to [limit] payments that went through [account] to somebody else, newest first. They don't change what it holds. */
    suspend fun through(
        account: Long,
        limit: Int = MAX_PAGE_ROWS,
    ): List<TransactionRow> =
        database.transactionWithResult {
            val ids =
                database.read.accountPagesQueries
                    .transactionsThroughAccount(account)
                    .awaitAsList()
                    .take(IN_LIMIT)
            val positions =
                positions(ids).sortedWith(compareByDescending<TransactionPosition> { it.date }.thenByDescending { it.id }).take(limit)
            rows(TransactionFilter(), positions)
        }

    /** The id of the newest transaction, for a list that starts there. */
    suspend fun newest(filter: TransactionFilter = TransactionFilter()): Long? =
        database.transactionWithResult { older(filter, NEWEST, 1).firstOrNull()?.id }

    internal companion object {
        val NEWEST = TransactionPosition("9999-99-99", Long.MAX_VALUE, Long.MAX_VALUE)

        /** How many transactions one part of a narrowed list looks through. */
        const val MOST_LOOKED_AT = 20_000
    }
}

private class CountedLeg(
    val transaction: Long,
    val asset: AssetKey,
    val amount: String,
    val date: String,
    val time: Long,
)

private fun startOfDay(date: String): Long = parseDate(date).atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()

internal suspend fun legLines(
    database: LedgerDatabase,
    transactions: List<Long>,
): Map<Long, List<LegLine>> {
    val told = database.repositories.accounts.toldApart()
    val parts =
        transactions
            .chunked(IN_LIMIT)
            .flatMap {
                database.read.accountPagesQueries
                    .subLegsByTransactions(it)
                    .awaitAsList()
            }.groupBy({ it.leg_id }, { Part(it.description, fromLedgerUnits(it.amount)) })
    return transactions
        .chunked(IN_LIMIT)
        .flatMap {
            database.read.queriesQueries
                .legsByTransactions(it)
                .awaitAsList()
        }.groupBy({ it.transaction_id }) {
            val assetKey = assetKey(it.asset_id, it.asset)
            LegLine(
                it.id,
                AccountName(accountKey(it.account_id, it.account), it.account_name ?: it.account, told[it.account_id].orEmpty()),
                AssetName(assetKey, it.symbol ?: it.asset),
                BigDecimal(it.amount),
                it.event_date,
                instantOf(it.timestamp, it.date_only),
                parts = parts[it.id].orEmpty(),
            )
        }
}

data class RecordDescription(
    val transaction: Long,
    val description: String,
)

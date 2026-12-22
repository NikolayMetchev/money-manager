package com.moneymanager.core.queries

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import kotlinx.datetime.LocalDate

/** Which transactions a list holds. Dates include both ends. With an account, the asset is that of the account's amounts. */
data class TransactionFilter(
    val account: AccountKey? = null,
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val asset: AssetKey? = null,
)

/** A place in the list, newest first. Its [encode]d form means nothing to a caller. */
data class TransactionPosition(
    val date: String,
    val id: Long,
) {
    fun encode(): String = "$date.$id"

    companion object {
        /** @throws IllegalArgumentException if [value] isn't what [encode] produced */
        fun decode(value: String): TransactionPosition {
            val parts = value.split('.')
            val id = parts.getOrNull(1)?.toLongOrNull()
            require(parts.size == 2 && id != null) { "Not a transactions cursor: '$value'" }
            return TransactionPosition(parseDate(parts[0]).toString(), id)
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
    val description: String,
    /** Why it didn't happen. It is listed and never counted. */
    val voidReason: String?,
    /** When one account is listed, its own amounts come first. */
    val legs: List<LegLine>,
)

data class TransactionPage(
    val rows: List<TransactionRow>,
    /** Where the older rows start, or null when there are none. */
    val older: TransactionPosition?,
    /** Where the newer rows start, or null when there are none. */
    val newer: TransactionPosition?,
)

/** The Transactions place, and an account's transactions with the balance after each. */
class TransactionQueries(
    private val database: MoneyManagerDatabase,
) {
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
        return database.transactionWithResult {
            val positions =
                when (anchor) {
                    PageAnchor.Newest -> older(filter, NEWEST, limit)
                    is PageAnchor.Older -> older(filter, anchor.position, limit)
                    is PageAnchor.Newer -> newer(filter, anchor.position, limit).asReversed()
                    is PageAnchor.At -> around(filter, anchor.transaction, limit)
                }
            val edge = (anchor as? PageAnchor.Older)?.position ?: (anchor as? PageAnchor.Newer)?.position
            val last = positions.lastOrNull()
            val first = positions.firstOrNull()
            TransactionPage(
                rows(filter, positions),
                older = (last ?: edge?.next())?.takeIf { older(filter, it, 1).isNotEmpty() },
                newer = (first ?: edge?.previous())?.takeIf { newer(filter, it, 1).isNotEmpty() },
            )
        }
    }

    private suspend fun around(
        filter: TransactionFilter,
        transaction: Long,
        limit: Int,
    ): List<TransactionPosition> {
        val date = database.queriesQueries.transactionDate(transaction).awaitAsOneOrNull()
        val target = TransactionPosition(requireNotNull(date) { "No transaction $transaction" }, transaction)
        val olderOnes = older(filter, target.next(), limit)
        require(olderOnes.firstOrNull() == target) { "Transaction $transaction isn't in this list" }
        val newerOnes = newer(filter, target, limit)
        val above = minOf(newerOnes.size, maxOf(limit / 2, limit - olderOnes.size))
        return newerOnes.take(above).asReversed() + olderOnes.take(limit - above)
    }

    // Positions are exclusive, so these move one past a row to include it.
    private fun TransactionPosition.next() = copy(id = id + 1)

    private fun TransactionPosition.previous() = copy(id = id - 1)

    private suspend fun older(
        filter: TransactionFilter,
        position: TransactionPosition,
        limit: Int,
    ): List<TransactionPosition> {
        val to = filter.to?.toString()
        val start = if (to != null && to < position.date) TransactionPosition(to, Long.MAX_VALUE) else position
        val from = filter.from?.toString().orEmpty()
        val asset = filter.asset.sqlKey()
        val size = limit.toLong()
        val queries = database.queriesQueries
        return when (val account = filter.account) {
            is AccountKey.Linked -> {
                queries
                    .accountPageOlder(account.id, from, start.date, start.id, asset, size)
                    .awaitAsList()
                    .map { TransactionPosition(it.event_date, it.id) }
            }

            is AccountKey.Named -> {
                queries
                    .unlinkedPageOlder(account.name, from, start.date, start.id, asset, size)
                    .awaitAsList()
                    .map { TransactionPosition(it.event_date, it.id) }
            }

            else -> {
                positions(queries.pageOlder(from, start.date, start.id, asset, size).awaitAsList())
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
        val start = if (from != null && from > position.date) TransactionPosition(from, Long.MIN_VALUE) else position
        val to = filter.to?.toString() ?: NEWEST.date
        val asset = filter.asset.sqlKey()
        val size = limit.toLong()
        val queries = database.queriesQueries
        return when (val account = filter.account) {
            is AccountKey.Linked -> {
                queries
                    .accountPageNewer(account.id, to, start.date, start.id, asset, size)
                    .awaitAsList()
                    .map { TransactionPosition(it.event_date, it.id) }
            }

            is AccountKey.Named -> {
                queries
                    .unlinkedPageNewer(account.name, to, start.date, start.id, asset, size)
                    .awaitAsList()
                    .map { TransactionPosition(it.event_date, it.id) }
            }

            else -> {
                positions(queries.pageNewer(to, start.date, start.id, asset, size).awaitAsList())
            }
        }
    }

    private suspend fun positions(ids: List<Long>): List<TransactionPosition> {
        val dates =
            database.queriesQueries
                .transactionsByIds(ids)
                .awaitAsList()
                .associate { it.id to it.event_date }
        return ids.map { TransactionPosition(dates.getValue(it), it) }
    }

    /** The rows at [positions], which are newest first. */
    private suspend fun rows(
        filter: TransactionFilter,
        positions: List<TransactionPosition>,
    ): List<TransactionRow> {
        if (positions.isEmpty()) return emptyList()
        val ids = positions.map { it.id }
        val stored =
            database.queriesQueries
                .transactionsByIds(ids)
                .awaitAsList()
                .associateBy { it.id }
        val legs = legLines(database, ids)
        val account = filter.account
        val balances = mutableMapOf<AssetKey, BigDecimal>()
        if (account != null) {
            val oldest = positions.last()
            for ([asset, amount] in legsBefore(account, oldest)) balances[asset] = (balances[asset] ?: BigDecimal.ZERO) + amount
        }
        return positions
            .asReversed()
            .map { position ->
                val transaction = stored.getValue(position.id)
                val void = transaction.void_reason.ifEmpty { null }
                val [own, others] = legs[position.id].orEmpty().partition { it.account.key == account }
                val running =
                    own.map { leg ->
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
                TransactionRow(position.id, transaction.event_date, transaction.description, void, running + others)
            }.asReversed()
    }

    /** The account's counted amounts older than [position]. */
    private suspend fun legsBefore(
        account: AccountKey,
        position: TransactionPosition,
    ): List<Pair<AssetKey, BigDecimal>> {
        val queries = database.queriesQueries
        val through = position.previous()
        return when (account) {
            is AccountKey.Linked -> {
                queries
                    .accountLegsThrough(account.id, through.date, through.id)
                    .awaitAsList()
                    .map { assetKey(it.asset_id, it.asset) to BigDecimal(it.amount) }
            }

            is AccountKey.Named -> {
                queries
                    .unlinkedLegsThrough(account.name, through.date, through.id)
                    .awaitAsList()
                    .map { assetKey(it.asset_id, it.asset) to BigDecimal(it.amount) }
            }

            is AccountKey.Comparison -> {
                emptyList()
            }
        }
    }

    /** The id of the newest transaction, for a list that starts there. */
    suspend fun newest(filter: TransactionFilter = TransactionFilter()): Long? =
        database.transactionWithResult { older(filter, NEWEST, 1).firstOrNull()?.id }

    private companion object {
        val NEWEST = TransactionPosition("9999-99-99", Long.MAX_VALUE)
    }
}

internal suspend fun legLines(
    database: MoneyManagerDatabase,
    transactions: List<Long>,
): Map<Long, List<LegLine>> =
    transactions
        .chunked(IN_LIMIT)
        .flatMap { database.queriesQueries.legsByTransactions(it).awaitAsList() }
        .groupBy({ it.transaction_id }) {
            val assetKey = assetKey(it.asset_id, it.asset)
            LegLine(
                it.id,
                AccountName(accountKey(it.account_id, it.account), it.account_name ?: it.account),
                AssetName(assetKey, it.symbol ?: it.asset),
                BigDecimal(it.amount),
            )
        }

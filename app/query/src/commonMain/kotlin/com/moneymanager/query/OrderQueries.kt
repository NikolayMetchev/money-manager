package com.moneymanager.query

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.feeAccountsInForce
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.domain.model.accounts.AccountName
import com.moneymanager.domain.model.accounts.Amount
import com.moneymanager.domain.model.accounts.Identifier
import com.moneymanager.observationmatcher.fromLedgerUnits

/** What the newest source says of an order. */
data class OrderTerms(
    val placedAt: Long,
    /** `BUY` or `SELL`. */
    val side: String,
    val state: String,
    val asset: String,
    val against: String,
    val quantity: BigDecimal?,
    /** Which of the two assets [quantity] is in: `ASSET` or `AGAINST`. */
    val quantityIn: String?,
    /** For one unit. */
    val limitPrice: BigDecimal?,
)

/** What the trades of an order add up to, without their fees. */
data class Filled(
    val asset: BigDecimal,
    val against: BigDecimal,
)

data class OrderEntry(
    val id: Long,
    val type: String,
    val number: String,
    /** Null for an order that only its trades mention. */
    val terms: OrderTerms?,
    val filled: Filled,
    /** The trades that filled it. */
    val transactions: List<Long>,
)

/** A trade that filled an order, with the fee it was charged. */
data class OrderTrade(
    val transaction: Long,
    val date: String,
    val legs: List<LegLine>,
    val fees: List<Amount>,
)

/** What one source said of an order. */
data class OrderState(
    val source: Long,
    val sourceName: String,
    val producedAt: String,
    val account: String,
    val terms: OrderTerms,
)

data class OrderDetail(
    val order: OrderEntry,
    val account: AccountName?,
    val trades: List<OrderTrade>,
    /** Newest first. */
    val states: List<OrderState>,
    val attributes: List<Identifier>,
)

/** An account's orders. They move nothing, so they are apart from its transactions. */
class OrderQueries(
    private val database: LedgerDatabase,
) {
    /** Newest first, up to [limit] of those that are in one of [states], which holds the ones only trades mention if null. */
    suspend fun orders(
        account: Long,
        states: Set<String>? = null,
        limit: Int = Int.MAX_VALUE,
    ): List<OrderEntry> =
        database.transactionWithResult {
            val queries = database.read.accountPagesQueries
            val members = members(account)
            val known =
                queries.ordersOfAccount(members).awaitAsList().map {
                    OrderHead(
                        it.id,
                        it.type,
                        it.number,
                        terms(it.placed_at, it.side, it.state, it.asset, it.against_asset, it.measured_in, it.quantity, it.price_limit),
                    )
                }
            val unknown =
                if (states == null) {
                    queries.tradeOnlyOrdersOfAccount(members).awaitAsList().map { OrderHead(it.id, it.type, it.number, null) }
                } else {
                    emptyList()
                }
            (known.filter { states == null || it.terms?.state in states } + unknown).take(limit).map { entry(it, members) }
        }

    /** Whether [account] has any order, which is what gives it a part for them. */
    suspend fun count(account: Long): Int =
        database.transactionWithResult {
            val members = members(account)
            database.read.accountPagesQueries
                .ordersOfAccount(members)
                .awaitAsList()
                .size +
                database.read.accountPagesQueries
                    .tradeOnlyOrdersOfAccount(members)
                    .awaitAsList()
                    .size
        }

    /** Null if there is no such order. */
    suspend fun order(id: Long): OrderDetail? =
        database.transactionWithResult {
            val queries = database.read.accountPagesQueries
            val head = queries.orderById(id).awaitAsOneOrNull() ?: return@transactionWithResult null
            val states = queries.orderStates(id).awaitAsList()
            val places = database.sourcePlacings()
            val newest = states.firstOrNull()
            val linked =
                database.read.queriesQueries
                    .allAccountNames()
                    .awaitAsList()
                    .associate { it.id to it.name }
            val trades =
                database.read.ordersQueries
                    .orderTransactions(id)
                    .awaitAsList()
            val legs = legLines(database, trades)
            val account =
                newest?.account_id
                    ?: trades
                        .firstNotNullOfOrNull { trade ->
                            legs[trade].orEmpty().firstNotNullOfOrNull { (it.account.key as? AccountKey.Linked)?.id }
                        }
            val members = account?.let { members(it) }.orEmpty()
            val entry =
                entry(
                    OrderHead(
                        head.id,
                        head.type,
                        head.number,
                        newest?.let {
                            terms(
                                it.placed_at,
                                it.side,
                                it.state,
                                it.asset,
                                it.against_asset,
                                it.measured_in,
                                it.quantity,
                                // A source that leaves the limit out says nothing against the one another source gives.
                                states.firstNotNullOfOrNull { state -> state.price_limit },
                            )
                        },
                    ),
                    members,
                )
            val dates =
                database.read.queriesQueries
                    .transactionsByIds(trades)
                    .awaitAsList()
                    .associate { it.id to it.event_date }
            val feeAccounts = members.mapNotNull { database.feeAccountsInForce()[it] }.toSet()
            OrderDetail(
                entry,
                account?.let { found -> linked[found]?.let { AccountName(AccountKey.Linked(found), it) } },
                trades
                    .sortedBy { dates[it] }
                    .map { trade ->
                        val moved = legs[trade].orEmpty()
                        OrderTrade(
                            trade,
                            dates.getValue(trade),
                            moved.filter { (it.account.key as? AccountKey.Linked)?.id in members },
                            moved
                                .filter { (it.account.key as? AccountKey.Linked)?.id in feeAccounts && it.amount > BigDecimal.ZERO }
                                .map { Amount(it.asset, it.amount) },
                        )
                    },
                states.map {
                    OrderState(
                        it.source_id,
                        places[it.source_id].orEmpty().displayName(it.source_name),
                        it.produced_at,
                        it.account.orEmpty(),
                        terms(
                            it.placed_at,
                            it.side,
                            it.state,
                            it.asset,
                            it.against_asset,
                            it.measured_in,
                            it.quantity,
                            it.price_limit,
                        ),
                    )
                },
                newest
                    ?.let {
                        database.read.ordersQueries
                            .orderAttributes(it.id)
                            .awaitAsList()
                    }.orEmpty()
                    .map(OrderAttributeMapper::map),
            )
        }

    private class OrderHead(
        val id: Long,
        val type: String,
        val number: String,
        val terms: OrderTerms?,
    )

    private suspend fun members(account: Long): List<Long> {
        val merges =
            database.read.entitiesQueries
                .activeMerges()
                .awaitAsList()
                .associate { it.entity_id to it.into_entity_id }

        fun survivor(id: Long) = generateSequence(id) { merges[it] }.take(merges.size + 1).last()
        val target = survivor(account)
        return listOf(target) + merges.keys.filter { survivor(it) == target }
    }

    private suspend fun entry(
        head: OrderHead,
        members: List<Long>,
    ): OrderEntry {
        val trades =
            database.read.ordersQueries
                .orderTransactions(head.id)
                .awaitAsList()
        val legs = legLines(database, trades)

        fun total(symbol: String?): BigDecimal =
            trades.fold(BigDecimal.ZERO) { sum, trade ->
                val moved =
                    legs[trade]
                        .orEmpty()
                        .filter { (it.account.key as? AccountKey.Linked)?.id in members && it.asset.symbol == symbol }
                        .fold(BigDecimal.ZERO) { net, leg -> net + leg.amount }
                sum + moved.abs()
            }
        return OrderEntry(
            head.id,
            head.type,
            head.number,
            head.terms,
            Filled(total(head.terms?.asset), total(head.terms?.against)),
            trades,
        )
    }

    private fun terms(
        placedAt: Long,
        side: String,
        state: String,
        asset: String?,
        against: String?,
        quantityIn: String?,
        quantity: String?,
        limitPrice: String?,
    ) = OrderTerms(
        placedAt,
        side,
        state,
        asset.orEmpty(),
        against.orEmpty(),
        quantity?.let(::fromLedgerUnits),
        quantityIn,
        limitPrice?.let(::fromLedgerUnits),
    )
}

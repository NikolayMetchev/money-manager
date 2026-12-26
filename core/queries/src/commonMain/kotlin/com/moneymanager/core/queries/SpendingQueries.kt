package com.moneymanager.core.queries

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.feeAccountsInForce
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import kotlinx.datetime.LocalDate

/** What came in and went out for one category in one asset. [category] is null for what has none yet. */
data class SpendingLine(
    val category: Long?,
    val asset: AssetName,
    val cameIn: BigDecimal,
    val wentOut: BigDecimal,
)

data class CategoryNode(
    val id: Long,
    val name: String,
    val parent: Long?,
)

/**
 * The Spending place: what did the money go on? Moving money between our own accounts isn't spending it, so what counts is
 * how much each transaction changed what we hold. A transaction that changes our holdings both ways is an exchange, of which
 * only the fees were spent. A refund is taken off what went out, in the category of its purchase.
 */
class SpendingQueries(
    private val database: MoneyManagerDatabase,
) {
    suspend fun categories(): List<CategoryNode> =
        database.queriesQueries.categoryTree().awaitAsList().map {
            CategoryNode(it.id, it.name, it.parent_id.takeIf { parent -> parent != 0L })
        }

    /** The totals of the days from [from] to [to], both included. */
    suspend fun period(
        from: LocalDate,
        to: LocalDate,
    ): List<SpendingLine> =
        database.transactionWithResult {
            val own = ownAccounts(database)
            val queries = database.queriesQueries
            val fees = database.feeAccountsInForce().values.toSet()
            val categories = queries.everyTransactionCategory().awaitAsList().associate { it.transaction_id to it.category_id }
            val refunds = queries.everyRefund().awaitAsList().toSet()
            val symbols = queries.everyAsset().awaitAsList().associate { it.id to it.symbol }
            val assets = mutableMapOf<AssetKey, AssetName>()
            val cameIn = mutableMapOf<Pair<Long?, AssetKey>, BigDecimal>()
            val wentOut = mutableMapOf<Pair<Long?, AssetKey>, BigDecimal>()
            val transactions =
                queries
                    .periodLegs(from.toString(), to.toString())
                    .awaitAsList()
                    .groupBy { it.transaction_id }
            for ([transaction, legs] in transactions) {
                val counted = legs.map { CountedAmount(it.account_id, assetKey(it.asset_id, it.asset), BigDecimal(it.amount)) }
                if (counted.none { it.account in own }) continue
                for (leg in legs) {
                    val key = assetKey(leg.asset_id, leg.asset)
                    if (key !in assets) assets[key] = AssetName(key, leg.asset_id?.let(symbols::get) ?: leg.asset)
                }
                val moved = moved(counted, own, fees)
                val category = categories[transaction]
                for ([asset, change] in moved) {
                    val line = category to asset
                    addSpent(change, transaction in refunds, line, cameIn, wentOut)
                }
            }
            (cameIn.keys + wentOut.keys)
                .map { line ->
                    SpendingLine(
                        line.first,
                        assets.getValue(line.second),
                        cameIn[line] ?: BigDecimal.ZERO,
                        wentOut[line] ?: BigDecimal.ZERO,
                    )
                }.sortedWith(compareBy({ it.category ?: Long.MAX_VALUE }, { it.asset.symbol }))
        }
}

/** One amount of a transaction as Spending and the totals of a list add it up. */
internal class CountedAmount(
    val account: Long?,
    val asset: AssetKey,
    val amount: BigDecimal,
)

/**
 * How a transaction changed what we hold, in each asset. Moving money between our own accounts isn't spending it, and of an
 * exchange only the fees were spent.
 */
internal fun moved(
    legs: List<CountedAmount>,
    own: Set<Long>,
    fees: Set<Long>,
): Map<AssetKey, BigDecimal> {
    fun sums(amounts: List<Pair<AssetKey, BigDecimal>>): Map<AssetKey, BigDecimal> =
        amounts.groupingBy { it.first }.fold(BigDecimal.ZERO) { total, [_, amount] -> total + amount }
    val changes = sums(legs.filter { it.account in own }.map { it.asset to it.amount })
    val exchange = changes.values.any { it > BigDecimal.ZERO } && changes.values.any { it < BigDecimal.ZERO }
    return if (exchange) sums(legs.filter { it.account in fees }.map { it.asset to -it.amount }) else changes
}

/** Adds [change] to what went out or came in: a [refund] is taken off what went out. */
internal fun <K> addSpent(
    change: BigDecimal,
    refund: Boolean,
    key: K,
    cameIn: MutableMap<K, BigDecimal>,
    wentOut: MutableMap<K, BigDecimal>,
) {
    when {
        change < BigDecimal.ZERO || (refund && change > BigDecimal.ZERO) -> wentOut[key] = (wentOut[key] ?: BigDecimal.ZERO) - change
        change > BigDecimal.ZERO -> cameIn[key] = (cameIn[key] ?: BigDecimal.ZERO) + change
    }
}

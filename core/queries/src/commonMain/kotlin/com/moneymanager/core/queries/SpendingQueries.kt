package com.moneymanager.core.queries

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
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
            val fees = queries.everyFeeAccount().awaitAsList().mapTo(mutableSetOf()) { it.fee_account_id }
            val feeLegs = queries.periodFeeLegs(from.toString(), to.toString()).awaitAsList().toSet()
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
                val mine = legs.filter { it.account_id in own }
                if (mine.isEmpty()) continue
                val changes = sums(mine.map { assetKey(it.asset_id, it.asset) to BigDecimal(it.amount) })
                for (leg in legs) {
                    val key = assetKey(leg.asset_id, leg.asset)
                    if (key !in assets) assets[key] = AssetName(key, leg.asset_id?.let(symbols::get) ?: leg.asset)
                }
                val exchange = changes.values.any { it > BigDecimal.ZERO } && changes.values.any { it < BigDecimal.ZERO }
                val moved =
                    if (exchange) {
                        sums(
                            legs.filter { it.id in feeLegs || it.account_id in fees }.map {
                                assetKey(it.asset_id, it.asset) to -BigDecimal(it.amount)
                            },
                        )
                    } else {
                        changes
                    }
                val category = categories[transaction]
                for ([asset, change] in moved) {
                    val line = category to asset
                    when {
                        change < BigDecimal.ZERO -> wentOut[line] = (wentOut[line] ?: BigDecimal.ZERO) - change
                        change > BigDecimal.ZERO && transaction in refunds -> wentOut[line] = (wentOut[line] ?: BigDecimal.ZERO) - change
                        change > BigDecimal.ZERO -> cameIn[line] = (cameIn[line] ?: BigDecimal.ZERO) + change
                    }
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

    private fun sums(amounts: List<Pair<AssetKey, BigDecimal>>): Map<AssetKey, BigDecimal> =
        amounts.groupingBy { it.first }.fold(BigDecimal.ZERO) { total, [_, amount] -> total + amount }
}

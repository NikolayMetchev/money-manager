package com.moneymanager.core.queries

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.engine.fromLedgerUnits
import kotlin.time.Instant

/** An amount that counts towards a figure: a whole amount of a transaction, or a part of one, which has a [description]. */
data class FigureAmount(
    val figure: String,
    val leg: Long,
    val description: String?,
    val amount: Amount,
)

/** What one transaction says about one subject's figures: a payslip is one. */
data class PayEntry(
    val subject: String,
    val transaction: Long,
    val date: String,
    val figures: List<FigureAmount>,
)

/** A total that a document states, as a P60's. */
data class StatedTotalEntry(
    val subject: String,
    val figure: String,
    val from: Instant,
    val to: Instant,
    val amount: Amount,
)

data class PayOverview(
    val entries: List<PayEntry>,
    val statedTotals: List<StatedTotalEntry>,
)

/** The Pay place. Nothing is stored for it: it is a view of transactions and stated totals, found by their figures. */
class PayQueries(
    private val database: MoneyManagerDatabase,
) {
    suspend fun overview(): PayOverview =
        database.transactionWithResult {
            val queries = database.queriesQueries
            val symbols = queries.everyAsset().awaitAsList().associate { it.id to it.symbol }

            fun asset(
                id: Long?,
                text: String,
            ) = AssetName(assetKey(id, text), id?.let(symbols::get) ?: text)

            val whole =
                queries.figureLegList().awaitAsList().map {
                    Found(
                        it.subject,
                        it.transaction_id,
                        it.event_date,
                        FigureAmount(it.figure, it.leg_id, null, Amount(asset(it.asset_id, it.asset), BigDecimal(it.amount))),
                    )
                }
            // Several records can support one amount, each listing its parts: those of one are taken, as the engine does.
            val parts =
                queries
                    .figureSubLineList()
                    .awaitAsList()
                    .groupBy { Triple(it.subject, it.figure, it.leg_id) }
                    .values
                    .flatMap { rows -> rows.filter { row -> row.record_line_id == rows.minOf { it.record_line_id } } }
                    .map {
                        Found(
                            it.subject,
                            it.transaction_id,
                            it.event_date,
                            FigureAmount(
                                it.figure,
                                it.leg_id,
                                it.description,
                                Amount(asset(it.asset_id, it.asset), fromLedgerUnits(it.amount)),
                            ),
                        )
                    }
            val entries =
                (whole.distinct() + parts)
                    .groupBy { it.subject to it.transaction }
                    .map { [_, found] ->
                        PayEntry(found.first().subject, found.first().transaction, found.first().date, found.map { it.amount })
                    }.sortedWith(compareBy({ it.subject }, { it.date }, { it.transaction }))
            val totals =
                queries.everyStatedTotal().awaitAsList().map {
                    StatedTotalEntry(
                        it.subject,
                        it.figure,
                        Instant.fromEpochSeconds(it.from_timestamp),
                        Instant.fromEpochSeconds(it.to_timestamp),
                        Amount(asset(it.asset_id, it.asset), BigDecimal(it.amount)),
                    )
                }
            PayOverview(entries, totals)
        }

    private data class Found(
        val subject: String,
        val transaction: Long,
        val date: String,
        val amount: FigureAmount,
    )
}

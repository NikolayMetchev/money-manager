package com.moneymanager.pages.accounts

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.queries.AccountKey
import com.moneymanager.core.queries.Filled
import com.moneymanager.core.queries.OrderDetail
import com.moneymanager.core.queries.OrderEntry
import com.moneymanager.core.queries.OrderTerms
import com.moneymanager.core.strategy.decimalRatio
import com.moneymanager.pages.parts.Figure
import com.moneymanager.pages.parts.Signs
import com.moneymanager.pages.parts.dateText
import com.moneymanager.pages.parts.figure
import com.moneymanager.pages.parts.timeText
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** Which of an account's orders are listed. */
enum class OrderChoice(
    val label: String,
    internal val states: Set<String>?,
) {
    ALL("All", null),
    OPEN("Open", setOf("OPEN")),
    DONE("Done", setOf("FILLED", "PARTLY_FILLED", "CANCELLED", "REJECTED")),
}

data class OrderRow(
    val order: Long,
    val placed: String,
    val what: String,
    val limit: String,
    val filled: String,
    val state: String,
)

data class OrderTradeLine(
    val transaction: Long,
    val date: String,
    val amounts: List<Figure>,
    val fee: String,
)

data class OrderPage(
    val title: String,
    val account: Long?,
    val facts: List<String>,
    /** How much of it was filled, and at what price for one. */
    val filled: List<String>,
    /** Only what its trades say is known. */
    val onlyTrades: Boolean,
    val trades: List<OrderTradeLine>,
    val history: List<String>,
)

private val STATE_WORDS =
    mapOf(
        "OPEN" to "Open",
        "FILLED" to "Filled",
        "PARTLY_FILLED" to "Partly filled",
        "CANCELLED" to "Cancelled",
        "REJECTED" to "Rejected",
    )

/** `Buy 3 ETH with GBP`, or `Buy ETH with 500 GBP` where the order says what to pay rather than what to get. */
private fun what(terms: OrderTerms): String {
    val buys = terms.side == "BUY"
    val inAgainst = terms.quantityIn == "AGAINST"
    val quantity = terms.quantity?.let { amountOf(it, if (inAgainst) terms.against else terms.asset) }
    val got = if (quantity == null || inAgainst) terms.asset else quantity
    val paid = if (quantity != null && inAgainst) quantity else terms.against
    return if (buys) "Buy $got with $paid" else "Sell $got for $paid"
}

private fun amountOf(
    value: BigDecimal,
    asset: String,
): String = figure(value, asset, signs = Signs.NONE).toString()

private fun at(millis: Long): String {
    val time = Instant.fromEpochMilliseconds(millis).toLocalDateTime(TimeZone.UTC)
    return "${dateText(time.date)} ${timeText(time.time)}"
}

internal fun orderRow(order: OrderEntry): OrderRow {
    val terms = order.terms
    return OrderRow(
        order.id,
        terms?.let { at(it.placedAt) }.orEmpty(),
        terms?.let(::what) ?: "${order.type} ${order.number}",
        terms?.limitPrice?.let { amountOf(it, terms.against) }.orEmpty(),
        terms?.let { amountOf(order.filled.asset, it.asset) }.orEmpty(),
        terms?.let { STATE_WORDS[it.state] ?: it.state } ?: "Only its trades are known",
    )
}

internal fun orderPage(
    detail: OrderDetail,
    decimals: Map<String, Int>,
): OrderPage {
    val order = detail.order
    val terms = order.terms
    return OrderPage(
        terms?.let(::what) ?: "${order.type} ${order.number}",
        (detail.account?.key as? AccountKey.Linked)?.id,
        listOfNotNull(
            "${order.type} ${order.number}",
            detail.account?.name,
            terms?.let { "Placed ${at(it.placedAt)}" },
            terms?.let { STATE_WORDS[it.state] ?: it.state },
            terms?.limitPrice?.let { "Limit ${amountOf(it, terms.against)}" },
        ) + detail.attributes.map { "${it.type}: ${it.value}" },
        terms?.let { filledLines(it, order.filled, decimals[it.against] ?: 2) }.orEmpty(),
        terms == null,
        detail.trades.map { trade ->
            OrderTradeLine(
                trade.transaction,
                dayText(trade.date),
                trade.legs.map { figure(it.amount, it.asset.symbol, it.asset.decimals ?: 0) },
                trade.fees.joinToString { "Fee ${amountOf(it.value, it.asset.symbol)}" },
            )
        },
        detail.states.map {
            val state = STATE_WORDS[it.terms.state] ?: it.terms.state
            "$state, according to ${it.sourceName} of ${dayText(it.producedAt.take(ISO_DAY))}"
        },
    )
}

private const val ISO_DAY = 10

/** `1,996.67 GBP each on average, and the limit was 2,000.00 GBP`, worked out from the trades. */
private fun filledLines(
    terms: OrderTerms,
    filled: Filled,
    decimals: Int,
): List<String> {
    if (filled.asset.compareTo(BigDecimal.ZERO) == 0) return listOf("Nothing of it has been filled")
    val asked = terms.quantity
    val done = if (terms.quantityIn == "AGAINST") filled.against else filled.asset
    val share =
        when {
            asked == null -> "Filled"
            done >= asked -> "Filled, all of it"
            else -> "Filled, part of it"
        }
    val average = average(filled.against, filled.asset, decimals)
    val limit = terms.limitPrice?.let { ", and the limit was ${amountOf(it, terms.against)}" }.orEmpty()
    return listOf(
        "$share: ${amountOf(filled.asset, terms.asset)} for ${amountOf(filled.against, terms.against)}",
        "${amountOf(average, terms.against)} each on average$limit",
    )
}

/** [total] for one of [quantity], rounded half up to [decimals] places. */
private fun average(
    total: BigDecimal,
    quantity: BigDecimal,
    decimals: Int,
): BigDecimal {
    val half = BigDecimal("5").movePointLeft(decimals + 1)
    val rounded = (BigDecimal(checkNotNull(decimalRatio(total.abs().toString(), quantity.abs().toString()))) + half).toString()
    val point = rounded.indexOf('.')
    return BigDecimal(if (point < 0) rounded else rounded.take(point + 1 + decimals).trimEnd('.'))
}

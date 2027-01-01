package com.moneymanager.query

import com.moneymanager.bigdecimal.BigDecimal

/** By the amount that is a fee, the amount of the account that paid it. */
fun TransactionDetail.feeLegs(): Map<Long, Long> {
    val lines = records.flatMap { it.lines }.associateBy { it.id }

    /** The amount given that a typed fee is part of, when the statement's own amount already held it. */
    fun payer(charged: Long): Long? {
        val line = lines[charged] ?: return null
        return legs
            .firstOrNull { it.leg.amount < BigDecimal.ZERO && it.leg.account.name == line.account && it.leg.asset.symbol == line.asset }
            ?.leg
            ?.id
    }
    return feeOf.entries
        .mapNotNull { [fee, charged] ->
            val feeLeg = lines[fee]?.leg ?: return@mapNotNull null
            val paid = lines[charged]?.leg ?: payer(charged) ?: return@mapNotNull null
            feeLeg to paid
        }.toMap()
}

/** One thing that a line of a record came from: a row of a file, or a place in an answer. */
internal data class LineItem(
    val line: Long,
    val record: Long,
    val leg: Long,
    val isFee: Boolean,
    val item: String,
)

/**
 * By the amount that is a fee, the amount that it was charged on: the one other amount of its record that came from just
 * what the fee came from, as when a source lists many conversions with a fee each. A fee that more than one amount, or
 * none, could be the charge of isn't paired.
 */
internal fun chargedOn(items: List<LineItem>): Map<Long, Long> =
    items
        .groupBy { it.record }
        .values
        .flatMap { record ->
            val lines = record.groupBy { it.line }.values.map { of -> of.first() to of.map { it.item }.outermost() }
            val [fees, others] = lines.partition { [line, _] -> line.isFee }
            fees.mapNotNull { [fee, from] ->
                others
                    .filter { [other, its] -> its == from && other.leg != fee.leg }
                    .map { it.first.leg }
                    .distinct()
                    .singleOrNull()
                    ?.let { fee.leg to it }
            }
        }.toMap()

/** Without the places that are inside another: a field says no more about what a line came from than its item. */
private fun List<String>.outermost(): Set<String> =
    filterTo(mutableSetOf()) { inner -> none { inner.startsWith("$it.") || inner.startsWith("$it[") } }

/** One amount of what was given or received, without the fees that were paid out of it, and without a sign. */
data class Exchanged(
    val leg: LegDetail,
    val amount: BigDecimal,
)

/**
 * What an exchange gave and what it received: every amount that isn't a fee, without its fees. A fee is apart, and isn't
 * part of the price. Both are empty for what isn't an exchange.
 */
fun TransactionDetail.exchangeSides(): Pair<List<Exchanged>, List<Exchanged>> {
    if (exchanged.isEmpty()) return emptyList<Exchanged>() to emptyList()
    val fees = feeLegs()
    val amounts =
        legs.filter { it.leg.id !in fees }.mapNotNull { leg ->
            val out = leg.leg.amount < BigDecimal.ZERO
            val paid =
                legs
                    .filter { fees[it.leg.id] == leg.leg.id }
                    .fold(BigDecimal.ZERO) { total, fee -> total + fee.leg.amount }
            val amount = leg.leg.amount.abs() - if (out) paid else BigDecimal.ZERO
            Exchanged(leg, amount).takeIf { amount > BigDecimal.ZERO }
        }
    return amounts.partition { it.leg.leg.amount < BigDecimal.ZERO }
}

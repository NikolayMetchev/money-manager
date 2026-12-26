package com.moneymanager.core.queries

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

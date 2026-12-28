package com.moneymanager.presenter.parts

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.csvimporter.decimalRatio

private const val PRICE_DIGITS = 6
private const val PRICE_PLACES = 2

/** [total] for one of [quantity], neither of which is zero or has a sign that counts, rounded half up to [decimals] places. */
fun perOne(
    total: BigDecimal,
    quantity: BigDecimal,
    decimals: Int,
): BigDecimal {
    val half = BigDecimal("5").movePointLeft(decimals + 1)
    val ratio = checkNotNull(decimalRatio(total.abs().toString(), quantity.abs().toString()))
    val rounded = (BigDecimal(ratio) + half).toString()
    val point = rounded.indexOf('.')
    return BigDecimal(if (point < 0) rounded else rounded.take(point + 1 + decimals).trimEnd('.'))
}

/**
 * "1 BTC was 15 ETH": the price of an exchange of [gave] of one asset for [got] of another. It is said for one of
 * whichever makes it one or more, to six digits or two places.
 */
fun priceSentence(
    gave: BigDecimal,
    gaveAsset: String,
    got: BigDecimal,
    gotAsset: String,
): String? {
    if (gave.compareTo(BigDecimal.ZERO) == 0 || got.compareTo(BigDecimal.ZERO) == 0) return null
    val forward = got.abs() >= gave.abs()
    val [one, other] = if (forward) gaveAsset to gotAsset else gotAsset to gaveAsset
    val [total, quantity] = if (forward) got to gave else gave to got
    val whole = perOne(total, quantity, 0).toString().length
    val places = maxOf(PRICE_DIGITS - whole, PRICE_PLACES)
    return "1 $one was ${figure(perOne(total, quantity, places), other, signs = Signs.NONE)}"
}

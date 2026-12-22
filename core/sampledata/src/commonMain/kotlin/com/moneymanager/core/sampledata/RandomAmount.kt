package com.moneymanager.core.sampledata

import com.moneymanager.bigdecimal.BigDecimal
import kotlin.random.Random

/**
 * A positive amount from [minMajor] to under [maxMajor] whole units, with no more decimals than [decimals], so it is one that
 * the asset can hold. Built from digits, as money is never a floating number.
 */
internal fun randomAmount(
    random: Random,
    decimals: Int,
    minMajor: Long,
    maxMajor: Long,
): BigDecimal {
    require(decimals >= 0 && minMajor >= 0 && maxMajor > minMajor)
    val major = random.nextLong(minMajor, maxMajor)
    val digits = CharArray(decimals) { '0' + random.nextInt(TEN) }
    // Nothing is not an amount: the smallest one stands in for it.
    if (major == 0L && decimals > 0 && digits.all { it == '0' }) digits[decimals - 1] = '1'
    val whole = if (major == 0L && decimals == 0) 1L else major
    return BigDecimal(if (decimals == 0) "$whole" else "$whole.${digits.concatToString()}")
}

private const val TEN = 10

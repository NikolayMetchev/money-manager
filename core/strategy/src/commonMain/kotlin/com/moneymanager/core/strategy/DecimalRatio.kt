package com.moneymanager.core.strategy

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.bigdecimal.BigInteger

private val TEN = BigInteger(10)
private val ONE = BigInteger(1)
private val TWO = BigInteger(2)
internal const val RATIO_SCALE = 18

/** Exact integer division with half-even rounding, for database quantities expressed as rational numbers. */
internal fun decimalRatio(
    numerator: String?,
    denominator: String?,
): String? {
    if (numerator == null || denominator == null) return null
    val plainNumerator = BigDecimal(numerator).toString()
    val plainDenominator = BigDecimal(denominator).toString()
    val n = BigInteger(plainNumerator.replace(".", "") + "0".repeat(plainDenominator.substringAfter('.', "").length))
    val d = BigInteger(plainDenominator.replace(".", "") + "0".repeat(plainNumerator.substringAfter('.', "").length))
    require(d != BigInteger.ZERO) { "Division by zero" }
    val divisor = d.abs()
    var remainder = BigInteger.ZERO
    val digits =
        buildString {
            for (digit in n.abs().toString() + "0".repeat(RATIO_SCALE)) {
                remainder = remainder * TEN + BigInteger(digit.digitToInt().toLong())
                var quotient = 0
                while (remainder >= divisor) {
                    remainder -= divisor
                    quotient++
                }
                append(quotient)
            }
        }
    val twiceRemainder = remainder * TWO
    val roundUp = twiceRemainder > divisor || (twiceRemainder == divisor && digits.last().digitToInt() % 2 != 0)
    val scaled = BigInteger(digits) + if (roundUp) ONE else BigInteger.ZERO
    val signed = if ((n < BigInteger.ZERO) != (d < BigInteger.ZERO)) -scaled else scaled
    val decimal = signed.toBigDecimal().movePointLeft(RATIO_SCALE).toString()
    return if ('.' in decimal) decimal.trimEnd('0').trimEnd('.') else decimal
}

package com.moneymanager.core.engine

import com.moneymanager.bigdecimal.BigDecimal

/** The value without an exponent, as sources write it. */
internal fun BigDecimal.plain(): String {
    val text = toString()
    val exponentAt = text.indexOfFirst { it == 'E' || it == 'e' }
    if (exponentAt < 0) return text
    val negative = text.startsWith('-')
    val mantissa = text.substring(if (negative) 1 else 0, exponentAt)
    val exponent = text.substring(exponentAt + 1).toInt()
    val point = mantissa.indexOf('.').let { if (it < 0) mantissa.length else it }
    val digits = mantissa.replace(".", "")
    val newPoint = point + exponent
    val body =
        when {
            newPoint <= 0 -> "0." + "0".repeat(-newPoint) + digits
            newPoint >= digits.length -> digits + "0".repeat(newPoint - digits.length)
            else -> digits.substring(0, newPoint) + "." + digits.substring(newPoint)
        }
    return if (negative) "-$body" else body
}

internal fun BigDecimal.decimals(): Int = plain().substringAfter('.', "").length

private fun BigDecimal.truncated(decimals: Int): BigDecimal {
    val text = plain()
    val point = text.indexOf('.')
    if (point < 0 || text.length - point - 1 <= decimals) return this
    return BigDecimal(text.substring(0, if (decimals == 0) point else point + 1 + decimals))
}

private fun BigDecimal.rounded(decimals: Int): BigDecimal {
    if (decimals() <= decimals) return this
    val cut = truncated(decimals)
    val dropped = plain().substringAfter('.')[decimals]
    if (dropped < '5') return cut
    val step = BigDecimal(if (decimals == 0) "1" else "0." + "0".repeat(decimals - 1) + "1")
    return if (this < BigDecimal.ZERO) cut - step else cut + step
}

/** Sources round differently, so two amounts agree if they do at the decimals both give, cut or rounded. */
internal fun agreeAtCommonDecimals(
    first: BigDecimal,
    second: BigDecimal,
): Boolean {
    // Cutting or rounding moves each by less than one, so amounts two or more apart never agree. Most sums tried are.
    if ((first - second).abs() >= TWO) return false
    val decimals = minOf(first.decimals(), second.decimals())
    return first.truncated(decimals).compareTo(second.truncated(decimals)) == 0 ||
        first.rounded(decimals).compareTo(second.rounded(decimals)) == 0
}

/** Every amount is kept in units of 10^-18 of its asset. */
const val LEDGER_DECIMALS = 18

/** Whether the ledger can hold the amount exactly. Zeros at its end are no extra precision: 1.50 is 1.5. */
fun BigDecimal.fitsLedger(): Boolean = decimals() <= LEDGER_DECIMALS

/** An amount the ledger can't hold is refused, never rounded. */
internal fun requireFitsLedger(amount: BigDecimal) =
    require(amount.fitsLedger()) { "An amount has more than $LEDGER_DECIMALS decimal places" }

private val TWO = BigDecimal("2")

/** The amount × 10^18 as a whole number, the form sub-lines and sub-legs are stored in. */
internal fun BigDecimal.toLedgerUnits(): String {
    requireFitsLedger(this)
    val text = plain()
    val negative = text.startsWith('-')
    val digits = text.removePrefix("-")
    val whole = digits.substringBefore('.')
    val fraction = digits.substringAfter('.', "")
    val units = (whole + fraction.padEnd(LEDGER_DECIMALS, '0')).trimStart('0').ifEmpty { "0" }
    return if (negative && units != "0") "-$units" else units
}

/** What a sub-leg or an order stores as text, as the amount it stands for. */
fun fromLedgerUnits(units: String): BigDecimal = BigDecimal(units).movePointLeft(LEDGER_DECIMALS)

package com.moneymanager.presenter.parts

import com.moneymanager.bigdecimal.BigDecimal

/** The most places that an amount can have (docs/v2/design/database). */
private const val MOST_DECIMALS = 18

private val PLAIN = Regex("""\d+(\.\d*)?|\.\d+""")
private val GROUPED = Regex("""\d{1,3}(,\d{3})+(\.\d*)?""")

/** What a person typed where an amount is asked for. */
sealed interface TypedAmount {
    data object Empty : TypedAmount

    data class Amount(
        val value: BigDecimal,
    ) : TypedAmount

    data class Wrong(
        val reason: String,
    ) : TypedAmount
}

/**
 * Reads a typed amount, such as `1,240.50`. Only a full stop starts the decimals: a comma is between thousands, and
 * anywhere else it is refused rather than guessed. [signed] takes a minus, as a saving in a list of parts has one.
 */
fun typedAmount(
    text: String,
    signed: Boolean = false,
): TypedAmount {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return TypedAmount.Empty
    val negative = trimmed.first() == '-' || trimmed.first() == MINUS
    if (negative && !signed) return TypedAmount.Wrong("Type the amount without a sign")
    val number = if (negative) trimmed.drop(1).trim() else trimmed
    if (!PLAIN.matches(number) && !GROUPED.matches(number)) return TypedAmount.Wrong("Not an amount, such as 1,240.50")
    val plain = number.replace(",", "").removeSuffix(".")
    if (plain.substringAfter('.', "").length > MOST_DECIMALS) {
        return TypedAmount.Wrong("At most $MOST_DECIMALS decimal places")
    }
    val value = BigDecimal(plain)
    return TypedAmount.Amount(if (negative) -value else value)
}

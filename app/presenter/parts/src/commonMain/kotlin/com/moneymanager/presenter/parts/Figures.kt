package com.moneymanager.presenter.parts

import com.moneymanager.bigdecimal.BigDecimal

/** The minus of an amount that went out. A hyphen is shorter than a plus, and breaks lines. */
const val MINUS = '−'

private const val GROUP = 3

/** Which signs an amount is shown with (docs/v2/design/ui/look.md, "Amounts"). */
enum class Signs {
    /** An amount that went in or out: it has a plus or a minus. */
    CHANGE,

    /** What an account holds: only a minus. */
    BALANCE,

    /** An amount that is neither, as between a person's own accounts, or one that stands where it says which way. */
    NONE,
}

/** An amount as it is written: the signed [number] and the code of its [asset]. [comesIn] is shown in green. */
data class Figure(
    val number: String,
    val asset: String,
    val comesIn: Boolean = false,
) {
    override fun toString(): String = "$number $asset"
}

/**
 * [value] in the asset [asset]. It has [decimals] places or more, such as 2 for pounds and none for a coin, and never
 * fewer than the value needs: nothing is rounded.
 */
fun figure(
    value: BigDecimal,
    asset: String,
    decimals: Int = 0,
    signs: Signs = Signs.CHANGE,
): Figure {
    val zero = value.compareTo(BigDecimal.ZERO) == 0
    val out = value < BigDecimal.ZERO
    val sign =
        when {
            zero || signs == Signs.NONE -> ""
            out -> MINUS.toString()
            signs == Signs.CHANGE -> "+"
            else -> ""
        }
    return Figure(sign + digits(value.abs(), decimals), asset, comesIn = signs == Signs.CHANGE && !out && !zero)
}

/** "1,204" */
fun counted(number: Int): String = digits(BigDecimal(number.toString()), 0)

/** A count and its noun, such as `3 payments`. */
fun counted(
    number: Int,
    what: String,
): String = counted(number.toLong(), what)

fun counted(
    number: Long,
    what: String,
    singularNumber: String = "1",
): String = if (number == 1L) "$singularNumber $what" else "${digits(BigDecimal(number.toString()), 0)} ${what}s"

/** The digits of a value that isn't below zero: thousands are apart, and it has at least [decimals] places. */
private fun digits(
    value: BigDecimal,
    decimals: Int,
): String {
    val plain = value.toString()
    val whole =
        plain
            .substringBefore('.')
            .reversed()
            .chunked(GROUP)
            .joinToString(",")
            .reversed()
    val fraction = plain.substringAfter('.', "").padEnd(decimals, '0')
    return if (fraction.isEmpty()) whole else "$whole.$fraction"
}

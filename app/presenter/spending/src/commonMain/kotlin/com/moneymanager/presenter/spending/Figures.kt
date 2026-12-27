package com.moneymanager.presenter.spending

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.accounts.AssetName
import com.moneymanager.presenter.parts.Figure
import com.moneymanager.presenter.parts.Signs
import com.moneymanager.presenter.parts.figure

internal val ZERO = BigDecimal.ZERO

internal fun BigDecimal.isZero(): Boolean = compareTo(ZERO) == 0

internal fun <T> Iterable<T>.total(amount: (T) -> BigDecimal): BigDecimal = fold(ZERO) { sum, item -> sum + amount(item) }

internal fun AssetName.written(
    value: BigDecimal,
    signs: Signs = Signs.BALANCE,
): Figure = figure(value, symbol, decimals ?: 0, signs)

/** "+32.40", "−62.00" or "same": more spending isn't marked as bad. */
internal fun AssetName.change(
    now: BigDecimal,
    before: BigDecimal,
): String {
    val difference = now - before
    return if (difference.isZero()) "same" else written(difference, Signs.CHANGE).number
}

/** "32.40 more than March". */
internal fun AssetName.changeWords(
    now: BigDecimal,
    before: BigDecimal,
    than: String,
): String {
    val difference = now - before
    if (difference.isZero()) return "The same as ${than.removePrefix("than ")}"
    val more = if (difference > ZERO) "more" else "less"
    return "${written(difference.abs(), Signs.NONE).number} $more $than"
}

/** How long a bar is, of the [largest] of its chart. Only for drawing: no figure is worked out from it. */
internal fun fraction(
    value: BigDecimal,
    largest: BigDecimal,
): Float = if (largest.isZero()) 0f else (value.toString().toFloat() / largest.toString().toFloat()).coerceIn(-1f, 1f)

internal fun largestOf(values: Iterable<BigDecimal>): BigDecimal = values.maxOfOrNull { it.abs() } ?: ZERO

/** The middle one, so that one large month doesn't move it; of an even number, the lower of the two in the middle. */
internal fun middle(values: List<BigDecimal>): BigDecimal? = values.sorted().getOrNull((values.size - 1) / 2)

package com.moneymanager.pages.accounts

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.queries.Amount
import com.moneymanager.core.queries.AssetName
import com.moneymanager.pages.parts.Figure
import com.moneymanager.pages.parts.Signs
import com.moneymanager.pages.parts.dateText
import com.moneymanager.pages.parts.figure
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

internal fun written(
    value: BigDecimal,
    asset: AssetName,
    signs: Signs = Signs.BALANCE,
): Figure = figure(value, asset.symbol, asset.decimals ?: 0, signs)

internal fun Amount.written(signs: Signs = Signs.BALANCE): Figure = written(value, asset, signs)

/** The default currency first, then the other currencies, then the rest by name. */
internal fun assetOrder(defaultCurrency: String?): Comparator<AssetName> =
    compareBy(
        {
            when {
                it.symbol == defaultCurrency -> 0
                it.kind == "CURRENCY" -> 1
                else -> 2
            }
        },
        { it.symbol },
    )

internal fun List<Amount>.ordered(defaultCurrency: String?): List<Amount> {
    val order = assetOrder(defaultCurrency)
    return sortedWith { a, b -> order.compare(a.asset, b.asset) }
}

internal fun dayOf(instant: Instant): LocalDate = instant.toLocalDateTime(TimeZone.UTC).date

internal fun dayText(date: String): String = dateText(LocalDate.parse(date))

internal fun counted(
    number: Long,
    what: String,
): String = "${figure(BigDecimal(number.toString()), what, signs = Signs.NONE)}${if (number == 1L) "" else "s"}"

private const val SHORT_MONTH = 3

/** A day as a row shows it, under the heading of its month: `30 Nov`. */
internal fun dayOfMonth(date: String): String {
    val [day, month] = dayText(date).split(' ')
    return "$day ${month.take(SHORT_MONTH)}"
}

/** `November 2026`. */
internal fun monthText(date: String): String = dayText(date).substringAfter(' ')

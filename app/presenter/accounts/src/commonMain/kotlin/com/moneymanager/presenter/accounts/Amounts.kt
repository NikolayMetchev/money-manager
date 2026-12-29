package com.moneymanager.presenter.accounts

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.accounts.Amount
import com.moneymanager.domain.model.accounts.AssetName
import com.moneymanager.presenter.parts.Figure
import com.moneymanager.presenter.parts.Signs
import com.moneymanager.presenter.parts.figure
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

fun written(
    value: BigDecimal,
    asset: AssetName,
    signs: Signs = Signs.BALANCE,
): Figure = figure(value, asset.symbol, asset.decimals ?: 0, signs)

fun Amount.written(signs: Signs = Signs.BALANCE): Figure = written(value, asset, signs)

/** The default currency first, then the other currencies, then the rest by name. */
fun assetOrder(defaultCurrency: String?): Comparator<AssetName> =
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

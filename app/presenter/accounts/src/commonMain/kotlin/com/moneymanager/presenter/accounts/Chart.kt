package com.moneymanager.presenter.accounts

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.accounts.AccountPeriod
import com.moneymanager.importengineapi.BalanceCheck
import com.moneymanager.presenter.parts.dateText
import kotlinx.datetime.LocalDate

/** A place in a chart: across and up from 0 to 1. */
data class ChartPoint(
    val across: Float,
    val up: Float,
)

/** What an account held of one asset over time. The level holds until the next payment. */
data class BalanceChart(
    val asset: String,
    val line: List<ChartPoint>,
    /** What statements say. */
    val dots: List<ChartPoint>,
    val top: String,
    val bottom: String,
    val from: String,
    val to: String,
)

/** Null with fewer than two days that something moved on: there is no line to draw. */
internal fun balanceChart(
    days: List<AccountPeriod>,
    checks: List<BalanceCheck>,
): BalanceChart? {
    if (days.size < 2) return null
    val asset = days.first().asset
    var running = BigDecimal.ZERO
    val levels =
        days.sortedBy { it.start }.map {
            running += it.cameIn - it.wentOut
            LocalDate.parse(it.start) to running
        }
    val stated =
        checks
            .filter { it.asset == asset.symbol }
            .flatMap { it.points }
            .map { dayOf(it.time) to it.stated }
            .filter { it.first >= levels.first().first && it.first <= levels.last().first }
    val values = levels.map { it.second } + stated.map { it.second } + BigDecimal.ZERO
    val bottom = values.min()
    val top = values.max()
    val start = levels.first().first.toEpochDays()
    val length = (levels.last().first.toEpochDays() - start).coerceAtLeast(1)

    // Only for drawing: no amount is ever read back from it.
    fun point(
        day: LocalDate,
        value: BigDecimal,
    ): ChartPoint {
        val height = (top - bottom).toString().toFloat()
        return ChartPoint(
            (day.toEpochDays() - start).toFloat() / length,
            if (height == 0f) 0f else (value - bottom).toString().toFloat() / height,
        )
    }
    return BalanceChart(
        asset.symbol,
        levels.map { point(it.first, it.second) },
        stated.map { point(it.first, it.second) },
        written(top, asset).toString(),
        written(bottom, asset).toString(),
        dateText(levels.first().first),
        dateText(levels.last().first),
    )
}

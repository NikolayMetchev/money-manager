package com.moneymanager.presenter.accounts

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.presenter.parts.Figure
import com.moneymanager.presenter.parts.Signs
import com.moneymanager.presenter.parts.dayText
import com.moneymanager.query.LegLine
import com.moneymanager.query.TransactionRow

/** A payment of others that went through an account on its way. */
data class ThroughLine(
    val transaction: Long,
    val day: String,
    val name: String,
    val amounts: List<Figure>,
    val struck: Boolean,
)

data class ThroughPage(
    val title: String,
    val lines: List<ThroughLine>,
    /** All of them, of which only the newest are listed. */
    val count: Int,
)

internal fun throughLine(row: TransactionRow): ThroughLine {
    val [gave, got] = row.legs.partition { it.amount < BigDecimal.ZERO }

    fun named(legs: List<LegLine>) = legs.map { it.account.name }.distinct().joinToString()
    return ThroughLine(
        row.id,
        dayText(row.date),
        listOf(named(gave), named(got)).filter { it.isNotEmpty() }.joinToString(" → "),
        got.map { written(it.amount, it.asset, Signs.NONE) },
        row.voidReason != null,
    )
}

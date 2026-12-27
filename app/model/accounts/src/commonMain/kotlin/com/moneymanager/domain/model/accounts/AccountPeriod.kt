package com.moneymanager.domain.model.accounts

import com.moneymanager.bigdecimal.BigDecimal

/** What one account had in a day, a month or a year, in one asset. [start] is `2026-03-14`, `2026-03` or `2026`. */
data class AccountPeriod(
    val start: String,
    val asset: AssetName,
    val cameIn: BigDecimal,
    val wentOut: BigDecimal,
    /** The transactions that moved something. */
    val payments: Int,
)

enum class PeriodLength(
    val characters: Int,
) {
    DAY(10),
    MONTH(7),
}

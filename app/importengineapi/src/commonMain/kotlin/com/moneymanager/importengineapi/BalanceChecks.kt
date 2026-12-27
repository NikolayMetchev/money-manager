package com.moneymanager.importengineapi

import com.moneymanager.bigdecimal.BigDecimal
import kotlin.time.Instant

/** One moment at which a source states an account's balance in an asset, and what our legs add up to then. */
data class BalancePoint(
    val time: Instant,
    /** The stated lines of this moment. Each of several rows of one second states one, and their order proves nothing. */
    val lines: List<Long>,
    /** The stated balance compared: the one that keeps the difference, else the nearest to ours. */
    val stated: BigDecimal,
    val ours: BigDecimal,
) {
    val difference: BigDecimal get() = stated - ours
}

/** Between [after] and [at], something is missing, extra or wrong: the difference changed by [change]. [legs] are ours in between. */
data class BalanceBreak(
    val after: BalancePoint,
    val at: BalancePoint,
    val change: BigDecimal,
    val legs: List<Long>,
)

data class BalanceCheck(
    /** Null for a balance of an account that isn't known. */
    val accountId: Long?,
    val account: String,
    val asset: String,
    val points: List<BalancePoint>,
    val breaks: List<BalanceBreak>,
) {
    /** What the account held before our first record: the first difference. It isn't an error. */
    val opening: BigDecimal? get() = points.firstOrNull()?.difference
}

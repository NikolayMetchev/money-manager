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
    /** With no [lines], a line of the complete list whose leaving the asset out states zero: where to see that it does. */
    val listedBy: Long? = null,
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
    /** What the account held before our first record: the first difference. It isn't a break. */
    val opening: BigDecimal? get() = points.firstOrNull()?.difference

    /**
     * The [opening] difference while no payment accounts for it. It may be what the account already held, or money counted
     * twice: nothing tells them apart, so it never counts as agreement.
     */
    val unreconciled: BigDecimal? get() = opening?.takeIf { it.compareTo(BigDecimal.ZERO) != 0 }

    val agrees: Boolean get() = breaks.isEmpty() && unreconciled == null
}

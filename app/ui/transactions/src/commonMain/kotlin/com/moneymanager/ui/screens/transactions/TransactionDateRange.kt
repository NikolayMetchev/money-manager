package com.moneymanager.ui.screens.transactions

import com.moneymanager.presenter.transactions.TransactionRange
import kotlinx.serialization.Serializable
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Instant

/**
 * The date range the person chose for an account's transactions, both ends inclusive and each optional. It is what
 * the filter fields edit and what is remembered; the presenter reads it as a [TransactionRange].
 */
@Serializable
internal data class TransactionDateRange(
    val from: Instant? = null,
    val to: Instant? = null,
) {
    val isActive: Boolean get() = from != null || to != null

    /** The presenter's range, whose end is exclusive: just after [to], so a row stamped exactly [to] stays. */
    fun toRange(): TransactionRange = TransactionRange(from, to?.let { it + 1.nanoseconds })
}

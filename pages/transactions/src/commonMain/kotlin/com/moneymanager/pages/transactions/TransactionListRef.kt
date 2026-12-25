package com.moneymanager.pages.transactions

import com.moneymanager.core.queries.TransactionFilter
import com.moneymanager.pages.frame.PageRef

/** The list of transactions that fit [filter], opened from another page, such as the payments of a category. */
data class TransactionListRef(
    val filter: TransactionFilter,
    /** The payment that the list opens at, with those around it. */
    val at: Long? = null,
) : PageRef

/** The record that a typed payment says again, so the two are one payment, and what the sources say was moved. */
data class Joins(
    val record: Long,
    val own: List<OwnAmount>,
)

/** The line of a source that says what moved on an account, which the typed amount puts right. */
data class OwnAmount(
    val line: Long,
    val account: Long,
    val asset: Long,
    val paid: Boolean,
)

/** The form that adds a payment, filled in with [form] by the page that offers it. */
data class AddPaymentRef(
    val form: PaymentForm,
    /** What it says again, if a page offers it that way. */
    val joins: Joins? = null,
) : PageRef

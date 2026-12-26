package com.moneymanager.pages.transactions

import com.moneymanager.core.queries.TransactionFilter
import com.moneymanager.pages.frame.PageRef

/** The list of transactions that fit [filter], opened from another page, such as the payments of a category. */
data class TransactionListRef(
    val filter: TransactionFilter,
) : PageRef

/** The form that adds a payment, filled in with [form] by the page that offers it. */
data class AddPaymentRef(
    val form: PaymentForm,
) : PageRef

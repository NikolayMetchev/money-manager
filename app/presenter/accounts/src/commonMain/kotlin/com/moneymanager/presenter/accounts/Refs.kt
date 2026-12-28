package com.moneymanager.presenter.accounts

import com.moneymanager.presenter.core.PageRef

/** The page of an account. */
data class AccountRef(
    val account: Long,
    /** The transaction to open the list at, with its row in the middle. */
    val at: Long? = null,
) : PageRef

/** The payments to or from an account that isn't known. */
data class UnidentifiedRef(
    val name: String,
) : PageRef

/** The payments of others that went through [account]. */
data class ThroughRef(
    val account: Long,
) : PageRef

/** Making [account] and another one account. [with] is the other, where it is known. */
data class MergeRef(
    val account: Long,
    val with: Long? = null,
) : PageRef

data class OrderRef(
    val order: Long,
) : PageRef

/** The form that adds an account. */
data object AddAccountRef : PageRef

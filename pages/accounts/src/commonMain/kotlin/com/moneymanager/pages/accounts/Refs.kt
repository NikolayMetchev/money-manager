package com.moneymanager.pages.accounts

import com.moneymanager.pages.frame.PageRef

/** The page of an account. */
data class AccountRef(
    val account: Long,
) : PageRef

/** The payments to or from an account that isn't known. */
data class UnidentifiedRef(
    val name: String,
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

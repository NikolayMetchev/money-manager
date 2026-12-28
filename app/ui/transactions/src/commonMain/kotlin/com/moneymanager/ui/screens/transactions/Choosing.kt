package com.moneymanager.ui.screens.transactions

import com.moneymanager.presenter.parts.PageAction

/** The list used to choose a payment for something else, such as to join one with it. */
internal class Choosing(
    val title: String,
    /** The payment it is chosen for, which the list leaves out. */
    val besides: Long,
    val cancel: PageAction,
    val onChoose: (Long) -> Unit,
)

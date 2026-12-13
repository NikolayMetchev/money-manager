package com.moneymanager.ui.screens.transactions

import androidx.compose.ui.unit.dp

/**
 * The transactions list's column layout, shared by its header and every row so their cells line up. The weighted
 * columns split whatever the fixed ones leave, so every row must reserve the same fixed width, whichever action
 * buttons it shows.
 */
internal object TransactionColumns {
    /** The reconciled tick and the transaction-type icon. */
    val ICON_WIDTH = 24.dp

    const val DATE_WEIGHT = 0.15f
    const val TIME_WEIGHT = 0.1f
    const val ACCOUNT_WEIGHT = 0.2f
    const val DESCRIPTION_WEIGHT = 0.25f
    const val AMOUNT_WEIGHT = 0.15f
    const val BALANCE_WEIGHT = 0.15f

    val CELL_PADDING = 8.dp

    /** One action button: edit, break down, audit, delete. */
    val ACTION_SLOT = 24.dp

    /** Every row reserves room for all four, leaving a gap where it doesn't offer one. */
    val ACTIONS_WIDTH = ACTION_SLOT * 4
}

package com.moneymanager.domain.model

import kotlin.time.Instant

data class AccountRow(
    val transactionId: TransactionId,
    val timestamp: Instant,
    val description: String,
    val accountId: AccountId,
    val transactionAmount: Money,
    val runningBalance: Money,
    val sourceAccountId: AccountId,
    val targetAccountId: AccountId,
    val isExcluded: Boolean = false,
    val isReconciled: Boolean = false,
    /** When this row is the main transaction of a fee link, the id of its linked fee transfer. */
    val feeTransferId: TransferId? = null,
    /** When this row IS a fee transfer, the id of the main transaction it belongs to. */
    val feeParentTransferId: TransferId? = null,
    /**
     * When this row is the funding leg of a pass-through (conduit) charge (card → conduit), the id of its
     * linked spend leg (conduit → merchant). See `com.moneymanager.domain.model.passthrough.PassThroughAccount`.
     */
    val passThroughSpendId: TransferId? = null,
    /** When this row IS the spend leg of a pass-through charge, the id of its funding leg. */
    val passThroughFundingId: TransferId? = null,
    /** When this row is a trade filling an exchange order, the id of that order. */
    val exchangeOrderId: ExchangeOrderId? = null,
    /** When this row is broken down into items (a payslip's gross pay into its earnings), how many, and the first. */
    val breakdownCount: Int = 0,
    val breakdownFirstItemId: TransferId? = null,
    /** When this row IS an item of a breakdown, the row it breaks down. */
    val breakdownWholeId: TransferId? = null,
    val kind: TransactionKind = TransactionKind.TRANSFER,
    /**
     * For a trade, its other leg as this account sees it: what was received for what this row spent (positive), or
     * what was spent for what it received (negative). Null for a transfer.
     */
    val counterAmount: Money? = null,
)

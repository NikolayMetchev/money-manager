package com.moneymanager.ui.screens.transactions

import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AccountRow
import com.moneymanager.domain.model.AssetId
import com.moneymanager.domain.model.ExchangeOrderId
import com.moneymanager.domain.model.TradeId
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.TransferId

/** What the list tells the screen about. */
internal class TransactionRowActions(
    val onEditClick: (Transfer) -> Unit,
    val onEditTradeClick: (TradeId) -> Unit,
    val onAuditClick: (TransferId) -> Unit,
    val onDeleteClick: (AccountRow) -> Unit,
    val onOrderLinkClick: (ExchangeOrderId) -> Unit,
    val loadBreakdown: (suspend (TransferId) -> List<Transfer>)?,
    val onBreakDownClick: ((TransferId) -> Unit)?,
    val onFeeLinkClick: (TransferId) -> Unit,
    val onAccountClick: (AccountId, String, AssetId?, TransferId?) -> Unit,
    val onAccountIdChange: (AccountId) -> Unit,
)

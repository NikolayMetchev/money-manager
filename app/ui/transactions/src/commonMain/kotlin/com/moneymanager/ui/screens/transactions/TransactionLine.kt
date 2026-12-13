package com.moneymanager.ui.screens.transactions

import com.moneymanager.domain.model.AccountRow
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.TransactionKind

/**
 * One line of the transactions list. A trade inside one account has a running-balance row per asset, and the line
 * shows it once: [row] is the leg it spent (its [AccountRow.counterAmount] the leg it received) and [counterBalance]
 * the received asset's running balance.
 */
internal data class TransactionLine(
    val row: AccountRow,
    val counterBalance: Money? = null,
)

/** [rows] as list lines, a trade's two legs in one account folded into one line where it spent. */
internal fun transactionLines(rows: List<AccountRow>): List<TransactionLine> {
    val tradeLegs =
        rows
            .filter { it.kind == TransactionKind.TRADE }
            .groupBy { it.transactionId.id to it.accountId }
            .filterValues { it.size == 2 }
    if (tradeLegs.isEmpty()) return rows.map { TransactionLine(it) }
    return rows.mapNotNull { row ->
        val legs = tradeLegs[row.transactionId.id to row.accountId] ?: return@mapNotNull TransactionLine(row)
        val spent = legs.firstOrNull { it.transactionAmount.isNegative() } ?: legs.first()
        if (row !== spent) return@mapNotNull null
        TransactionLine(spent, counterBalance = legs.first { it !== spent }.runningBalance)
    }
}

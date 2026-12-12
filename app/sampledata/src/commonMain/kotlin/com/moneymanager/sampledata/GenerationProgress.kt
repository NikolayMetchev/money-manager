package com.moneymanager.sampledata

// Rough shares of observed wall-clock for the three write phases; see GenerationProgress.fraction.
private const val TRANSFER_PHASE_WEIGHT = 0.6f
private const val TRADE_ORDER_PHASE_WEIGHT = 0.25f
private const val REFRESH_PHASE_WEIGHT = 0.15f

data class GenerationProgress(
    val size: DataSize = DataSize.LARGE,
    val accountsCreated: Int = 0,
    val totalAccounts: Int = 0,
    val transactionsCreated: Int = 0,
    val totalTransactions: Int = 0,
    val tradesCreated: Int = 0,
    val totalTrades: Int = 0,
    val ordersCreated: Int = 0,
    val totalOrders: Int = 0,
    val refreshed: Boolean = false,
    val currentOperation: String = "Initializing...",
) {
    /**
     * Overall progress across all three write phases. Transfers dominate but do not finish the job —
     * counting only them left the bar pinned at 100% while trades, orders and the balance refresh
     * still ran. The weights are rough shares of observed wall-clock.
     */
    val fraction: Float
        get() {
            val transfers = if (totalTransactions > 0) transactionsCreated.toFloat() / totalTransactions else 0f
            val tradesAndOrders =
                if (totalTrades + totalOrders > 0) {
                    (tradesCreated + ordersCreated).toFloat() / (totalTrades + totalOrders)
                } else {
                    0f
                }
            val refresh = if (refreshed) 1f else 0f
            return transfers * TRANSFER_PHASE_WEIGHT +
                tradesAndOrders * TRADE_ORDER_PHASE_WEIGHT +
                refresh * REFRESH_PHASE_WEIGHT
        }
}

package com.moneymanager.ui

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.moneymanager.database.di.AppServices
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.ApiRequestId
import com.moneymanager.domain.model.ApiSessionId
import com.moneymanager.domain.model.TransferId
import com.moneymanager.ui.navigation.NavigationHistory
import com.moneymanager.ui.navigation.Screen
import com.moneymanager.ui.screens.orders.ExchangeOrderAuditScreen
import com.moneymanager.ui.screens.orders.OrderDetailScreen
import com.moneymanager.ui.screens.orders.OrdersScreen

/** An exchange account's orders, one order's fills, and its audit history. */
internal fun exchangeOrderEntries(
    entries: EntryProviderScope<NavKey>,
    services: AppServices,
    accounts: () -> List<Account>,
    navigationHistory: NavigationHistory,
    onApiSourceClick: (ApiSessionId, ApiRequestId, String) -> Unit,
) {
    entries.entry<Screen.ExchangeOrders> { screen ->
        OrdersScreen(
            accountId = screen.accountId,
            exchangeOrderRepository = services.transactions.exchangeOrderRepository,
            onOrderClick = { orderId ->
                navigationHistory.navigateTo(Screen.ExchangeOrderDetail(orderId))
            },
            onBack = { navigationHistory.navigateBack() },
        )
    }
    entries.entry<Screen.ExchangeOrderDetail> { screen ->
        OrderDetailScreen(
            orderId = screen.orderId,
            exchangeOrderRepository = services.transactions.exchangeOrderRepository,
            onFillTradeClick = { fill ->
                // A trade shares the transaction_id space, so the transactions
                // screen's scroll-to accepts its id as a TransferId.
                val account = accounts().find { it.id == fill.fromAccountId }
                navigationHistory.navigateTo(
                    Screen.AccountTransactions(
                        accountId = fill.fromAccountId,
                        accountName = account?.name ?: fill.fromAccountId.toString(),
                        scrollToTransferId = TransferId(fill.id.id),
                    ),
                )
            },
            onFillTradeAuditClick = { fill ->
                // The trade audit screen resolves a trade by its shared
                // transaction id, so its TransferId reaches its trade_audit trail.
                navigationHistory.navigateTo(Screen.AuditHistory(TransferId(fill.id.id)))
            },
            onAuditClick = { orderId ->
                navigationHistory.navigateTo(Screen.ExchangeOrderAuditHistory(orderId))
            },
            onBack = { navigationHistory.navigateBack() },
        )
    }
    entries.entry<Screen.ExchangeOrderAuditHistory> { screen ->
        ExchangeOrderAuditScreen(
            orderId = screen.orderId,
            auditRepository = services.audit.auditRepository,
            onApiSourceClick = onApiSourceClick,
            onBack = { navigationHistory.navigateBack() },
        )
    }
}

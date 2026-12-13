package com.moneymanager.ui.screens.transactions

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AccountRow
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.TransactionKind
import com.moneymanager.domain.model.TransferId
import com.moneymanager.presenter.error.ProvideSchemaAwareScope
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import com.moneymanager.ui.util.ScreenSizeClass
import com.moneymanager.ui.util.formatAmount
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Clock

@OptIn(ExperimentalTestApi::class)
internal class TradeRowTest {
    private val now = Clock.System.now()
    private val usd = Currency(id = CurrencyId(1L), code = "USD", name = "US Dollar", scaleFactor = 100)
    private val btc = Currency(id = CurrencyId(2L), code = "BTC", name = "Bitcoin", scaleFactor = 100)
    private val exchange = Account(id = AccountId(10L), name = "Exchange", openingDate = now)
    private val bank = Account(id = AccountId(11L), name = "Bank", openingDate = now)

    private val tradeRow =
        AccountRow(
            transactionId = TransferId(20L),
            timestamp = now,
            description = "Buy BTC",
            accountId = exchange.id,
            transactionAmount = Money(-50_000, usd),
            runningBalance = Money(10_000, usd),
            sourceAccountId = exchange.id,
            targetAccountId = exchange.id,
            kind = TransactionKind.TRADE,
            counterAmount = Money(1, btc),
        )

    private val transferRow =
        AccountRow(
            transactionId = TransferId(21L),
            timestamp = now,
            description = "Top up",
            accountId = exchange.id,
            transactionAmount = Money(60_000, usd),
            runningBalance = Money(60_000, usd),
            sourceAccountId = bank.id,
            targetAccountId = exchange.id,
        )

    @Test
    fun tradeRow_showsBothLegs_andTransferRowShowsOne() {
        runMoneyManagerComposeUiTest {
            setContent {
                ProvideSchemaAwareScope {
                    Column {
                        AccountTransactionCard(tradeRow, listOf(exchange, bank), ScreenSizeClass.Expanded)
                        AccountTransactionCard(transferRow, listOf(exchange, bank), ScreenSizeClass.Expanded)
                    }
                }
            }
            waitForIdle()

            onAllNodesWithTag("tradeCounterAmount").assertCountEquals(1)
            onNodeWithTag("tradeCounterAmount").assertTextEquals("⇄ ${formatAmount(Money(1, btc))}")
        }
    }

    @Test
    fun tradeAndTransferRows_lineUpTheirAmountAndBalanceColumns() {
        runMoneyManagerComposeUiTest {
            setContent {
                ProvideSchemaAwareScope {
                    Column(modifier = Modifier.width(1200.dp)) {
                        // The transfer offers "Break down…" and the trade doesn't, so they show different buttons.
                        AccountTransactionCard(
                            tradeRow,
                            listOf(exchange, bank),
                            ScreenSizeClass.Expanded,
                            onBreakDownClick = {},
                        )
                        AccountTransactionCard(
                            transferRow,
                            listOf(exchange, bank),
                            ScreenSizeClass.Expanded,
                            onBreakDownClick = {},
                        )
                    }
                }
            }
            waitForIdle()

            listOf("transactionAmountCell", "transactionBalanceCell").forEach { tag ->
                val [trade, transfer] = onAllNodesWithTag(tag).fetchSemanticsNodes().map { it.boundsInRoot }
                assertEquals(trade.left, transfer.left, "$tag starts at the same x")
                assertEquals(trade.right, transfer.right, "$tag ends at the same x")
            }
        }
    }
}

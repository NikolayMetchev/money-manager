package com.moneymanager.ui.screens.transactions

import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AccountRow
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.TransactionKind
import com.moneymanager.domain.model.TransferId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

internal class TransactionLineTest {
    private val gbp = Currency(id = CurrencyId(1L), code = "GBP", name = "Pound", scaleFactor = 100)
    private val btc = Currency(id = CurrencyId(2L), code = "BTC", name = "Bitcoin", scaleFactor = 100)
    private val exchange = AccountId(10L)
    private val bank = AccountId(11L)

    private fun row(
        id: Long,
        amount: Money,
        balance: Money,
        kind: TransactionKind = TransactionKind.TRADE,
    ) = AccountRow(
        transactionId = TransferId(id),
        timestamp = Instant.fromEpochMilliseconds(id),
        description = "row $id",
        accountId = exchange,
        transactionAmount = amount,
        runningBalance = balance,
        sourceAccountId = exchange,
        targetAccountId = exchange,
        kind = kind,
    )

    @Test
    fun aTradeInsideOneAccount_isOneLineOnItsSpentLeg_withTheReceivedBalance() {
        val received = row(1, Money(5, btc), Money(7, btc))
        val spent = row(1, Money(-1000, gbp), Money(2000, gbp))
        val transfer = row(2, Money(3000, gbp), Money(3000, gbp), TransactionKind.TRANSFER)

        val lines = transactionLines(listOf(received, spent, transfer))

        assertEquals(listOf(TransactionLine(spent, counterBalance = Money(7, btc)), TransactionLine(transfer)), lines)
    }

    @Test
    fun aTradeWithOneLegLoaded_orBetweenAccounts_staysAsItIs() {
        val onlyLeg = row(1, Money(-1000, gbp), Money(2000, gbp))
        val crossAccount = row(2, Money(5, btc), Money(5, btc)).copy(sourceAccountId = bank)

        val lines = transactionLines(listOf(onlyLeg, crossAccount))

        assertEquals(listOf(TransactionLine(onlyLeg), TransactionLine(crossAccount)), lines)
    }
}

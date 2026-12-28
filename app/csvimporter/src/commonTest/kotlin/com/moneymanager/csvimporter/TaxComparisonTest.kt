package com.moneymanager.csvimporter

import com.moneymanager.builtin.ACCOINTING_EXCEL
import com.moneymanager.builtin.KOINLY_CSV
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TaxComparisonTest {
    @Test
    fun `a Koinly trade retains the fee in its separate currency`() {
        val strategy = KOINLY_CSV
        val fields =
            mapOf(
                "ID (read-only)" to "K1",
                "Date (UTC)" to "2024-01-02 12:30:00",
                "Type" to "trade",
                "From Wallet (read-only)" to "Example Exchange;1",
                "From Amount" to "2",
                "From Currency" to "BTC;1",
                "To Wallet (read-only)" to "Example Exchange;1",
                "To Amount" to "70000",
                "To Currency" to "GBP;2",
                "Fee Amount" to "0.01",
                "Fee Currency" to "ETH;3",
                "Deleted" to "false",
            )
        val result = strategy.readRows(requireNotNull(strategy.recognise).columns.map { fields[it].orEmpty() })
        assertEquals(emptyList(), result.unread)
        val record = result.records.single()
        assertEquals("Koinly", strategy.comparison)
        assertEquals(2, record.lines.count { it.exchanged })
        assertEquals(
            listOf("Example Exchange" to "-0.01", "Fees" to "0.01"),
            record.lines.filter { !it.exchanged }.map { it.accountName() to it.amount.toString() },
        )
    }

    @Test
    fun `Accointing associates reciprocal wallet rows into one transfer`() {
        val strategy = ACCOINTING_EXCEL
        val from =
            mapOf(
                "timeExecuted" to "2/1/2024 12:30:00",
                "type" to "withdraw",
                "soldCurrency" to "BTC",
                "soldQuantity" to "2",
                "walletName" to "Wallet A",
                "id" to "A",
                "associatedTransferId" to "B",
                "classification" to "internal",
            )
        val to =
            mapOf(
                "timeExecuted" to "2/1/2024 12:31:00",
                "type" to "deposit",
                "boughtCurrency" to "BTC",
                "boughtQuantity" to "1.99",
                "walletName" to "Wallet B",
                "id" to "B",
                "associatedTransferId" to "A",
                "classification" to "internal",
            )
        val columns = requireNotNull(strategy.recognise).columns
        val result = strategy.readRows(columns.map { from[it].orEmpty() }, columns.map { to[it].orEmpty() })
        assertEquals(emptyList(), result.unread)
        assertEquals("Accointing", strategy.comparison)
        val record = result.records.single()
        assertEquals(listOf("Wallet A" to "-2", "Transfer difference" to "0.01", "Wallet B" to "1.99"), record.amounts())
        assertEquals(
            2,
            record.lines
                .single { it.accountName() == "Transfer difference" }
                .rows.size,
        )
        assertTrue(
            result.records
                .single()
                .lines
                .none { it.exchanged },
        )
    }
}

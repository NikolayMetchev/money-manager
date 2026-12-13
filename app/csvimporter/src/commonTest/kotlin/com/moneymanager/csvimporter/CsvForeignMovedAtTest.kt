package com.moneymanager.csvimporter

import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.csv.CsvColumn
import com.moneymanager.domain.model.csv.CsvColumnId
import com.moneymanager.domain.model.csv.CsvRow
import com.moneymanager.domain.model.rules.ForeignAmount
import com.moneymanager.domain.model.rules.RuleAction
import com.moneymanager.domain.model.rules.StrategyRule
import com.moneymanager.domain.model.rules.ValueExpr
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.days
import kotlin.uuid.Uuid

/** A foreign amount that moved after the row (ForeignAmount.movedAt) dates the transfer then, and its conversion at the row's time. */
internal class CsvForeignMovedAtTest : CsvTransferMapperFixture() {
    private val euro = Currency(id = CurrencyId(2L), code = "EUR", name = "Euro", scaleFactor = 100)

    private val foreignColumns =
        columns +
            listOf(
                CsvColumn(CsvColumnId(Uuid.random()), 4, "Local amount"),
                CsvColumn(CsvColumnId(Uuid.random()), 5, "Local currency"),
                CsvColumn(CsvColumnId(Uuid.random()), 6, "Settled"),
            )

    private fun mapRow(
        settled: String,
        extraRules: List<StrategyRule> = emptyList(),
    ): MappingResult.Success {
        val base = createStrategy()
        val foreign =
            StrategyRule(
                actions =
                    listOf(
                        RuleAction.Foreign(
                            ForeignAmount(
                                amount = ValueExpr(listOf("Local amount")),
                                currency = ValueExpr(listOf("Local currency")),
                                movedAt = ValueExpr(listOf("Settled")),
                            ),
                        ),
                    ),
            )
        val strategy = base.copy(config = base.config.copy(rules = base.config.rules + foreign + extraRules))
        val mapper =
            TransferMapper(
                strategy = strategy,
                columns = foreignColumns,
                existingAccounts = mapOf("Payee Account" to testTargetAccount),
                existingCurrencies = mapOf(testCurrencyId to testCurrency, euro.id to euro),
                existingCurrenciesByCode = mapOf("GBP" to testCurrency, "EUR" to euro),
            )
        val result =
            mapper.mapRow(
                CsvRow(rowIndex = 1, values = listOf("15/12/2024", "Paris", "-50.00", "Payee Account", "-58.00", "EUR", settled)),
            )
        return assertIs<MappingResult.Success>(result)
    }

    @Test
    fun theTransferIsDatedWhenTheForeignAmountMovedAndItsConversionAtTheRow() {
        val result = mapRow(settled = "17/12/2024")
        val conversion = assertNotNull(result.conversion)
        val convertedAt = assertNotNull(conversion.convertedAt)
        assertEquals(2.days, result.transfer.timestamp - convertedAt)
        assertEquals("EUR", result.transfer.amount.asset.code)
    }

    @Test
    fun aBalanceWithoutItsOwnTimeCountsTheRowAtItsOwnTime() {
        val balance = StrategyRule(actions = listOf(RuleAction.Balance(amount = ValueExpr(listOf("Amount")))))
        val result = mapRow(settled = "17/12/2024", extraRules = listOf(balance))
        assertNotNull(result.reportedBalance)
        assertEquals(result.conversion?.convertedAt, result.reportedBalanceAt)
    }

    @Test
    fun aBlankMovedAtLeavesBothAtTheRowTime() {
        val result = mapRow(settled = "")
        assertNull(assertNotNull(result.conversion).convertedAt)
        assertEquals(mapRow(settled = "17/12/2024").conversion?.convertedAt, result.transfer.timestamp)
    }
}

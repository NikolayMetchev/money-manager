package com.moneymanager.csvimporter

import com.moneymanager.bigdecimal.BigInteger
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.csv.CsvRow
import com.moneymanager.domain.model.csvstrategy.AmountMode
import com.moneymanager.domain.model.csvstrategy.AmountParsingMapping
import com.moneymanager.domain.model.csvstrategy.TransferField
import com.moneymanager.domain.model.rules.RuleAction
import com.moneymanager.domain.model.rules.RuleValue
import com.moneymanager.domain.model.rules.StrategyRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

internal class CsvTransferBasicsTest : CsvTransferMapperFixture() {
    @Test
    fun `mapRow successfully maps valid row with existing account`() {
        val strategy = createStrategy()
        val mapper =
            TransferMapper(
                strategy = strategy,
                columns = columns,
                existingAccounts = mapOf("Payee Account" to testTargetAccount),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
            )

        val row = CsvRow(rowIndex = 1, values = listOf("15/12/2024", "Test payment", "-50.00", "Payee Account"))
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        assertEquals("Test payment", result.transfer.description)
        assertEquals(testSourceAccountId, result.transfer.sourceAccountId)
        assertEquals(testTargetAccountId, result.transfer.targetAccountId)
        assertEquals(BigInteger(5000L), result.transfer.amount.amount)
    }

    @Test
    fun `mapRow reads a column a rule sets from whichever column the file has`() {
        val base = createStrategy()
        // "Amount" is where one export keeps the value and "Gross" where another does; a rule gathers them under "Total".
        val total = StrategyRule(actions = listOf(RuleAction.SetValue("Total", RuleValue.read("Amount", "Gross"))))
        val strategy =
            base.copy(
                config =
                    base.config.copy(
                        rules = listOf(total) + base.config.rules,
                        fieldMappings =
                            base.config.fieldMappings +
                                (
                                    TransferField.AMOUNT to
                                        AmountParsingMapping(
                                            fieldType = TransferField.AMOUNT,
                                            mode = AmountMode.SINGLE_COLUMN,
                                            amountColumnName = "Total",
                                        )
                                ),
                    ),
            )
        val grossColumns = columns.map { if (it.originalName == "Amount") it.copy(originalName = "Gross") else it }
        val mapper =
            TransferMapper(
                strategy = strategy,
                columns = grossColumns,
                existingAccounts = mapOf("Payee Account" to testTargetAccount),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
            )

        val result = mapper.mapRow(CsvRow(rowIndex = 1, values = listOf("15/12/2024", "Test payment", "-50.00", "Payee Account")))

        assertIs<MappingResult.Success>(result)
        assertEquals(BigInteger(5000L), result.transfer.amount.amount)
    }

    @Test
    fun `mapRow identifies new account when account not found`() {
        val strategy = createStrategy()
        val mapper =
            TransferMapper(
                strategy = strategy,
                columns = columns,
                existingAccounts = emptyMap(),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
            )

        val row = CsvRow(rowIndex = 1, values = listOf("15/12/2024", "Test payment", "-50.00", "New Payee"))
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        assertEquals("New Payee", result.newAccountName)
    }
}

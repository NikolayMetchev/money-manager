package com.moneymanager.csvimporter

import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.csv.CsvRow
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.ConditionOp
import com.moneymanager.domain.model.rules.RuleAction
import com.moneymanager.domain.model.rules.StrategyRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

internal class CsvTransferValidationTest : CsvTransferMapperFixture() {
    @Test
    fun `mapRow returns error for invalid date format`() {
        val strategy = createStrategy()
        val mapper =
            TransferMapper(
                strategy = strategy,
                columns = columns,
                existingAccounts = mapOf("Payee Account" to testTargetAccount),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
            )

        val row = CsvRow(rowIndex = 1, values = listOf("invalid-date", "Test payment", "-50.00", "Payee Account"))
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Error>(result)
        assertEquals(1L, result.rowIndex)
    }

    @Test
    fun `mapRow returns error when currency not found`() {
        val strategy = createStrategy()
        val mapper =
            TransferMapper(
                strategy = strategy,
                columns = columns,
                existingAccounts = mapOf("Payee Account" to testTargetAccount),
                existingCurrencies = emptyMap(),
                existingCurrenciesByCode = emptyMap(),
            )

        val row = CsvRow(rowIndex = 1, values = listOf("15/12/2024", "Test payment", "-50.00", "Payee Account"))
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Error>(result)
        assertTrue(result.errorMessage.contains("Currency"))
    }

    @Test
    fun `mapRow flips accounts when amount is positive and flipAccountsOnPositive is true`() {
        val strategy = createStrategy(flipAccountsOnPositive = true)
        val mapper =
            TransferMapper(
                strategy = strategy,
                columns = columns,
                existingAccounts = mapOf("Payee Account" to testTargetAccount),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
            )

        val row = CsvRow(rowIndex = 1, values = listOf("15/12/2024", "Incoming payment", "100.00", "Payee Account"))
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        assertEquals(testTargetAccountId, result.transfer.sourceAccountId)
        assertEquals(testSourceAccountId, result.transfer.targetAccountId)
    }

    @Test
    fun `mapRow does not flip accounts when amount is negative`() {
        val strategy = createStrategy(flipAccountsOnPositive = true)
        val mapper =
            TransferMapper(
                strategy = strategy,
                columns = columns,
                existingAccounts = mapOf("Payee Account" to testTargetAccount),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
            )

        val row = CsvRow(rowIndex = 1, values = listOf("15/12/2024", "Outgoing payment", "-100.00", "Payee Account"))
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        assertEquals(testSourceAccountId, result.transfer.sourceAccountId)
        assertEquals(testTargetAccountId, result.transfer.targetAccountId)
    }

    @Test
    fun `prepareImport collects valid transfers and errors`() {
        val strategy = createStrategy()
        val mapper =
            TransferMapper(
                strategy = strategy,
                columns = columns,
                existingAccounts = mapOf("Payee Account" to testTargetAccount),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
            )

        val rows =
            listOf(
                CsvRow(rowIndex = 1, values = listOf("15/12/2024", "Valid payment", "-50.00", "Payee Account")),
                CsvRow(rowIndex = 2, values = listOf("invalid-date", "Invalid payment", "-25.00", "Payee Account")),
                CsvRow(rowIndex = 3, values = listOf("16/12/2024", "Another valid", "-75.00", "Payee Account")),
            )

        val preparation = mapper.prepareImport(rows)

        assertEquals(2, preparation.validTransfers.size)
        assertEquals(1, preparation.errorRows.size)
        assertEquals(2L, preparation.errorRows[0].rowIndex)
    }

    @Test
    fun `prepareImport reports the rows a rule skipped apart from the errors`() {
        val strategy = createStrategy()
        val skipPending =
            StrategyRule(conditions = listOf(Condition("Description", ConditionOp.EQUALS, "Pending")), actions = listOf(RuleAction.Skip))
        val mapper =
            TransferMapper(
                strategy = strategy.copy(config = strategy.config.copy(rules = listOf(skipPending) + strategy.config.rules)),
                columns = columns,
                existingAccounts = mapOf("Payee Account" to testTargetAccount),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
            )

        val preparation =
            mapper.prepareImport(
                listOf(
                    CsvRow(rowIndex = 1, values = listOf("15/12/2024", "Pending", "-50.00", "Payee Account")),
                    CsvRow(rowIndex = 2, values = listOf("16/12/2024", "Settled", "-75.00", "Payee Account")),
                ),
            )

        assertEquals(listOf(1L), preparation.skippedRowIndexes)
        assertEquals(listOf(2L), preparation.validTransfers.map { it.rowIndex })
        assertTrue(preparation.errorRows.isEmpty())
    }

    @Test
    fun `prepareImport collects new accounts to create`() {
        val strategy = createStrategy()
        val mapper =
            TransferMapper(
                strategy = strategy,
                columns = columns,
                existingAccounts = mapOf("Existing Payee" to testTargetAccount),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
            )

        val rows =
            listOf(
                CsvRow(rowIndex = 1, values = listOf("15/12/2024", "Payment 1", "-50.00", "Existing Payee")),
                CsvRow(rowIndex = 2, values = listOf("16/12/2024", "Payment 2", "-25.00", "New Payee 1")),
                CsvRow(rowIndex = 3, values = listOf("17/12/2024", "Payment 3", "-75.00", "New Payee 2")),
                CsvRow(rowIndex = 4, values = listOf("18/12/2024", "Payment 4", "-30.00", "New Payee 1")),
            )

        val preparation = mapper.prepareImport(rows)

        assertEquals(4, preparation.validTransfers.size)
        assertEquals(2, preparation.newAccounts.size)
        assertTrue(preparation.newAccounts.any { it.name == "New Payee 1" })
        assertTrue(preparation.newAccounts.any { it.name == "New Payee 2" })
    }
}

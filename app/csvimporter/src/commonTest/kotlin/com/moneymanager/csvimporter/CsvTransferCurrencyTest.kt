package com.moneymanager.csvimporter

import com.moneymanager.bigdecimal.BigInteger
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.CsvImportStrategyId
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.csv.CsvColumn
import com.moneymanager.domain.model.csv.CsvColumnId
import com.moneymanager.domain.model.csv.CsvRow
import com.moneymanager.domain.model.csvstrategy.AccountFromRulesMapping
import com.moneymanager.domain.model.csvstrategy.AmountMode
import com.moneymanager.domain.model.csvstrategy.AmountParsingMapping
import com.moneymanager.domain.model.csvstrategy.CsvImportStrategy
import com.moneymanager.domain.model.csvstrategy.CsvStrategyConfig
import com.moneymanager.domain.model.csvstrategy.CurrencyLookupMapping
import com.moneymanager.domain.model.csvstrategy.DateTimeParsingMapping
import com.moneymanager.domain.model.csvstrategy.DirectColumnMapping
import com.moneymanager.domain.model.csvstrategy.HardCodedAccountMapping
import com.moneymanager.domain.model.csvstrategy.TransferField
import com.moneymanager.domain.model.rules.AccountNaming
import com.moneymanager.domain.model.rules.AccountSide
import com.moneymanager.domain.model.rules.StrategyRule
import com.moneymanager.domain.model.rules.ValueExpr
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.uuid.Uuid

internal class CsvTransferCurrencyTest : CsvTransferMapperFixture() {
    @Test
    fun `mapRow handles amounts with currency symbols`() {
        val strategy = createStrategy()
        val mapper =
            TransferMapper(
                strategy = strategy,
                columns = columns,
                existingAccounts = mapOf("Payee Account" to testTargetAccount),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
            )

        val row = CsvRow(rowIndex = 1, values = listOf("15/12/2024", "Test payment", "£50.00", "Payee Account"))
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        assertEquals(BigInteger(5000L), result.transfer.amount.amount)
    }

    @Test
    fun `mapRow handles amounts with thousand separators`() {
        val strategy = createStrategy()
        val mapper =
            TransferMapper(
                strategy = strategy,
                columns = columns,
                existingAccounts = mapOf("Payee Account" to testTargetAccount),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
            )

        val row = CsvRow(rowIndex = 1, values = listOf("15/12/2024", "Large payment", "1,234.00", "Payee Account"))
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        assertEquals(BigInteger(123400L), result.transfer.amount.amount)
    }

    @Test
    fun `mapRow with CurrencyLookupMapping parses currency from column`() {
        val columnsWithCurrency =
            listOf(
                CsvColumn(CsvColumnId(Uuid.random()), 0, "Date"),
                CsvColumn(CsvColumnId(Uuid.random()), 1, "Description"),
                CsvColumn(CsvColumnId(Uuid.random()), 2, "Amount"),
                CsvColumn(CsvColumnId(Uuid.random()), 3, "Payee"),
                CsvColumn(CsvColumnId(Uuid.random()), 4, "Currency"),
            )

        val now = Clock.System.now()
        val strategyWithCurrencyColumn =
            CsvImportStrategy(
                id = CsvImportStrategyId(Uuid.random()),
                name = "Test Strategy With Currency Column",
                config =
                    CsvStrategyConfig(
                        rules =
                            listOf(
                                StrategyRule.accounts(AccountSide.TARGET, listOf(AccountNaming(value = ValueExpr(listOf("Payee"))))),
                            ),
                        identificationColumns = setOf("Date", "Description", "Amount", "Currency"),
                        fieldMappings =
                            mapOf(
                                TransferField.SOURCE_ACCOUNT to
                                    HardCodedAccountMapping(
                                        fieldType = TransferField.SOURCE_ACCOUNT,
                                        accountId = testSourceAccountId,
                                    ),
                                TransferField.TARGET_ACCOUNT to
                                    AccountFromRulesMapping(TransferField.TARGET_ACCOUNT),
                                TransferField.TIMESTAMP to
                                    DateTimeParsingMapping(
                                        fieldType = TransferField.TIMESTAMP,
                                        dateColumnName = "Date",
                                        dateFormat = "dd/MM/yyyy",
                                    ),
                                TransferField.DESCRIPTION to
                                    DirectColumnMapping(fieldType = TransferField.DESCRIPTION, value = ValueExpr(listOf("Description"))),
                                TransferField.AMOUNT to
                                    AmountParsingMapping(
                                        fieldType = TransferField.AMOUNT,
                                        mode = AmountMode.SINGLE_COLUMN,
                                        amountColumnName = "Amount",
                                    ),
                                TransferField.CURRENCY to
                                    CurrencyLookupMapping(fieldType = TransferField.CURRENCY, value = ValueExpr(listOf("Currency"))),
                            ),
                    ),
                createdAt = now,
                updatedAt = now,
            )

        val mapper =
            TransferMapper(
                strategy = strategyWithCurrencyColumn,
                columns = columnsWithCurrency,
                existingAccounts = mapOf("Payee Account" to testTargetAccount),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
            )

        val row =
            CsvRow(rowIndex = 1, values = listOf("15/12/2024", "Test payment", "-50.00", "Payee Account", "GBP"))
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Success>(result)
        assertEquals("Test payment", result.transfer.description)
        assertEquals(testCurrencyId, result.transfer.amount.asset.id)
        assertEquals(BigInteger(5000L), result.transfer.amount.amount)
    }

    @Test
    fun `mapRow with CurrencyLookupMapping returns error when currency code not found`() {
        val columnsWithCurrency =
            listOf(
                CsvColumn(CsvColumnId(Uuid.random()), 0, "Date"),
                CsvColumn(CsvColumnId(Uuid.random()), 1, "Description"),
                CsvColumn(CsvColumnId(Uuid.random()), 2, "Amount"),
                CsvColumn(CsvColumnId(Uuid.random()), 3, "Payee"),
                CsvColumn(CsvColumnId(Uuid.random()), 4, "Currency"),
            )

        val now = Clock.System.now()
        val strategyWithCurrencyColumn =
            CsvImportStrategy(
                id = CsvImportStrategyId(Uuid.random()),
                name = "Test Strategy With Currency Column",
                config =
                    CsvStrategyConfig(
                        rules =
                            listOf(
                                StrategyRule.accounts(AccountSide.TARGET, listOf(AccountNaming(value = ValueExpr(listOf("Payee"))))),
                            ),
                        identificationColumns = setOf("Date", "Description", "Amount", "Currency"),
                        fieldMappings =
                            mapOf(
                                TransferField.SOURCE_ACCOUNT to
                                    HardCodedAccountMapping(
                                        fieldType = TransferField.SOURCE_ACCOUNT,
                                        accountId = testSourceAccountId,
                                    ),
                                TransferField.TARGET_ACCOUNT to
                                    AccountFromRulesMapping(TransferField.TARGET_ACCOUNT),
                                TransferField.TIMESTAMP to
                                    DateTimeParsingMapping(
                                        fieldType = TransferField.TIMESTAMP,
                                        dateColumnName = "Date",
                                        dateFormat = "dd/MM/yyyy",
                                    ),
                                TransferField.DESCRIPTION to
                                    DirectColumnMapping(fieldType = TransferField.DESCRIPTION, value = ValueExpr(listOf("Description"))),
                                TransferField.AMOUNT to
                                    AmountParsingMapping(
                                        fieldType = TransferField.AMOUNT,
                                        mode = AmountMode.SINGLE_COLUMN,
                                        amountColumnName = "Amount",
                                    ),
                                TransferField.CURRENCY to
                                    CurrencyLookupMapping(fieldType = TransferField.CURRENCY, value = ValueExpr(listOf("Currency"))),
                            ),
                    ),
                createdAt = now,
                updatedAt = now,
            )

        val mapper =
            TransferMapper(
                strategy = strategyWithCurrencyColumn,
                columns = columnsWithCurrency,
                existingAccounts = mapOf("Payee Account" to testTargetAccount),
                existingCurrencies = mapOf(testCurrencyId to testCurrency),
                existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
            )

        // Use a currency code that doesn't exist in the map
        val row =
            CsvRow(rowIndex = 1, values = listOf("15/12/2024", "Test payment", "-50.00", "Payee Account", "USD"))
        val result = mapper.mapRow(row)

        assertIs<MappingResult.Error>(result)
        assertTrue(result.errorMessage.contains("Currency"))
    }
}

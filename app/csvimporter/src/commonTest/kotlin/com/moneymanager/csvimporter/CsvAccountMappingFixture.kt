package com.moneymanager.csvimporter

import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.CsvImportStrategyId
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.CurrencyScaleFactors
import com.moneymanager.domain.model.accountmapping.AccountMapping
import com.moneymanager.domain.model.csv.CsvColumn
import com.moneymanager.domain.model.csv.CsvColumnId
import com.moneymanager.domain.model.csv.CsvRow
import com.moneymanager.domain.model.csvstrategy.AccountFromRulesMapping
import com.moneymanager.domain.model.csvstrategy.AmountMode
import com.moneymanager.domain.model.csvstrategy.AmountParsingMapping
import com.moneymanager.domain.model.csvstrategy.CsvImportStrategy
import com.moneymanager.domain.model.csvstrategy.CsvStrategyConfig
import com.moneymanager.domain.model.csvstrategy.DateTimeParsingMapping
import com.moneymanager.domain.model.csvstrategy.DirectColumnMapping
import com.moneymanager.domain.model.csvstrategy.HardCodedAccountMapping
import com.moneymanager.domain.model.csvstrategy.HardCodedCurrencyMapping
import com.moneymanager.domain.model.csvstrategy.TransferField
import com.moneymanager.domain.model.rules.AccountNaming
import com.moneymanager.domain.model.rules.AccountSide
import com.moneymanager.domain.model.rules.StrategyRule
import com.moneymanager.domain.model.rules.ValueExpr
import com.moneymanager.regex.compileRegex
import kotlin.test.Test
import kotlin.time.Clock
import kotlin.uuid.Uuid

/**
 * Tests for CsvAccountMapping integration with TransferMapper.
 *
 * These tests verify that persisted account mappings are applied BEFORE
 * the standard name-based account lookup, enabling:
 * 1. Renamed accounts to be matched by their original CSV values
 * 2. Multiple CSV values to be consolidated to a single account
 */
internal abstract class CsvAccountMappingFixture {
    protected val testCurrencyId = CurrencyId(1L)

    protected val testCurrency =
        Currency(
            id = testCurrencyId,
            code = "GBP",
            name = "British Pound",
            scaleFactor = CurrencyScaleFactors.DEFAULT_SCALE_FACTOR,
        )

    protected val testSourceAccountId = AccountId(1)

    protected val strategyId = CsvImportStrategyId(Uuid.random())

    protected val columns =
        listOf(
            CsvColumn(CsvColumnId(Uuid.random()), 0, "Date"),
            CsvColumn(CsvColumnId(Uuid.random()), 1, "Description"),
            CsvColumn(CsvColumnId(Uuid.random()), 2, "Amount"),
            CsvColumn(CsvColumnId(Uuid.random()), 3, "Payee"),
        )

    protected fun createStrategy(): CsvImportStrategy {
        val now = Clock.System.now()
        return CsvImportStrategy(
            id = strategyId,
            name = "Test Strategy",
            config =
                CsvStrategyConfig(
                    rules = listOf(StrategyRule.accounts(AccountSide.TARGET, listOf(AccountNaming(value = ValueExpr(listOf("Payee")))))),
                    identificationColumns = setOf("Date", "Description", "Amount"),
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
                                HardCodedCurrencyMapping(
                                    fieldType = TransferField.CURRENCY,
                                    currencyId = testCurrencyId,
                                ),
                        ),
                ),
            createdAt = now,
            updatedAt = now,
        )
    }

    protected fun createAccountMapping(
        id: Long,
        pattern: String,
        accountId: AccountId,
        strategyId: CsvImportStrategyId? = null,
    ): AccountMapping {
        val now = Clock.System.now()
        return AccountMapping(
            id = id,
            strategyId = strategyId,
            valuePattern = compileRegex(pattern, RegexOption.IGNORE_CASE),
            accountId = accountId,
            createdAt = now,
            updatedAt = now,
        )
    }

    protected fun mapperWith(
        accountMappings: List<AccountMapping>,
        existingAccounts: Map<String, Account> = emptyMap(),
    ): TransferMapper =
        TransferMapper(
            strategy = createStrategy(),
            columns = columns,
            existingAccounts = existingAccounts,
            existingCurrencies = mapOf(testCurrencyId to testCurrency),
            existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
            accountMappings = accountMappings,
        )

    protected fun payeeRow() = CsvRow(rowIndex = 1, values = listOf("15/12/2024", "Transfer", "-50.00", "Foo"))

    protected val columnsWithType =
        listOf(
            CsvColumn(CsvColumnId(Uuid.random()), 0, "Date"),
            CsvColumn(CsvColumnId(Uuid.random()), 1, "Description"),
            CsvColumn(CsvColumnId(Uuid.random()), 2, "Amount"),
            CsvColumn(CsvColumnId(Uuid.random()), 3, "Name"),
            CsvColumn(CsvColumnId(Uuid.random()), 4, "Type"),
        )

    protected fun createStrategyWithRegex(): CsvImportStrategy {
        val now = Clock.System.now()
        return CsvImportStrategy(
            id = strategyId,
            name = "Strategy With Regex",
            config =
                CsvStrategyConfig(
                    rules =
                        listOf(
                            StrategyRule.accounts(
                                AccountSide.TARGET,
                                listOf(
                                    AccountNaming(value = ValueExpr(listOf("Name")), pattern = ".*generic.*", name = "Generic"),
                                    AccountNaming(value = ValueExpr(listOf("Name", "Type"))),
                                ),
                            ),
                        ),
                    identificationColumns = setOf("Date", "Description", "Amount", "Name", "Type"),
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
                                HardCodedCurrencyMapping(
                                    fieldType = TransferField.CURRENCY,
                                    currencyId = testCurrencyId,
                                ),
                        ),
                ),
            createdAt = now,
            updatedAt = now,
        )
    }

    // A strategy whose SOURCE and TARGET both read the same column, with the source assigned a fixed
    // account by an always-match rule (like Crypto.com's card strategy: source = "My Card").
    protected fun createStrategySharingDescriptionColumn(): CsvImportStrategy {
        val now = Clock.System.now()
        val base = createStrategyWithRegex()
        return base.copy(
            config =
                base.config.copy(
                    fieldMappings =
                        base.config.fieldMappings +
                            (TransferField.SOURCE_ACCOUNT to AccountFromRulesMapping(TransferField.SOURCE_ACCOUNT)),
                    rules =
                        listOf(
                            StrategyRule.accounts(
                                AccountSide.SOURCE,
                                listOf(
                                    AccountNaming(value = ValueExpr(listOf("Description")), pattern = "^", name = "My Card"),
                                    AccountNaming(value = ValueExpr(listOf("Description"))),
                                ),
                            ),
                            StrategyRule.accounts(AccountSide.TARGET, listOf(AccountNaming(value = ValueExpr(listOf("Description"))))),
                        ),
                ),
            updatedAt = now,
        )
    }
}

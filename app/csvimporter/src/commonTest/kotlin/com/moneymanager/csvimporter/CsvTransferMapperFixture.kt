package com.moneymanager.csvimporter

import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountAttribute
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AttributeType
import com.moneymanager.domain.model.AttributeTypeId
import com.moneymanager.domain.model.CsvImportStrategyId
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.accountmapping.AccountMapping
import com.moneymanager.domain.model.csv.CsvColumn
import com.moneymanager.domain.model.csv.CsvColumnId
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
import com.moneymanager.domain.model.passthrough.PassThroughAccount
import com.moneymanager.domain.model.passthrough.PassThroughAccountId
import com.moneymanager.domain.model.passthrough.PassThroughRule
import com.moneymanager.domain.model.rules.AccountNaming
import com.moneymanager.domain.model.rules.AccountSide
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.ConditionOp
import com.moneymanager.domain.model.rules.RuleAction
import com.moneymanager.domain.model.rules.StrategyRule
import com.moneymanager.domain.model.rules.ValueExpr
import com.moneymanager.importengineapi.PassThroughDetector
import com.moneymanager.regex.compileRegex
import kotlin.test.Test
import kotlin.time.Clock
import kotlin.uuid.Uuid

internal abstract class CsvTransferMapperFixture {
    protected val testCurrencyId = CurrencyId(1L)

    protected val testCurrency =
        Currency(
            id = testCurrencyId,
            code = "GBP",
            name = "British Pound",
            scaleFactor = 100,
        )

    protected val testSourceAccountId = AccountId(1)

    protected val testTargetAccountId = AccountId(2)

    protected val testTargetAccount =
        Account(
            id = testTargetAccountId,
            name = "Payee Account",
            openingDate = Clock.System.now(),
        )

    protected val columns =
        listOf(
            CsvColumn(CsvColumnId(Uuid.random()), 0, "Date"),
            CsvColumn(CsvColumnId(Uuid.random()), 1, "Description"),
            CsvColumn(CsvColumnId(Uuid.random()), 2, "Amount"),
            CsvColumn(CsvColumnId(Uuid.random()), 3, "Payee"),
        )

    protected fun createStrategy(
        flipAccountsOnPositive: Boolean = false,
        negateValues: Boolean = false,
    ): CsvImportStrategy {
        val now = Clock.System.now()
        return CsvImportStrategy(
            id = CsvImportStrategyId(Uuid.random()),
            name = "Test Strategy",
            config =
                CsvStrategyConfig(
                    rules =
                        listOfNotNull(
                            StrategyRule(
                                conditions = listOf(Condition("Amount", if (negateValues) ConditionOp.NEGATIVE else ConditionOp.POSITIVE)),
                                actions = listOf(RuleAction.SetDirection(incoming = true)),
                            ).takeIf { flipAccountsOnPositive },
                            StrategyRule.accounts(AccountSide.TARGET, listOf(AccountNaming(value = ValueExpr(listOf("Payee"))))),
                        ),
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

    /** Every row the [conditions] admit runs through the Curve conduit. */
    protected fun throughCurve(conditions: List<Condition> = emptyList()): StrategyRule =
        StrategyRule(conditions = conditions, actions = listOf(RuleAction.ThroughConduit("Curve")))

    protected fun conduitMapper(
        conduit: StrategyRule,
        passThroughs: List<PassThroughAccount> = emptyList(),
    ): TransferMapper {
        val strategy = createStrategy()
        return TransferMapper(
            strategy = strategy.copy(config = strategy.config.copy(rules = strategy.config.rules + conduit)),
            columns = columns,
            existingAccounts = emptyMap(),
            existingCurrencies = mapOf(testCurrencyId to testCurrency),
            existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
            passThroughDetector = passThroughs.takeIf { it.isNotEmpty() }?.let { PassThroughDetector(it) },
        )
    }

    // Mirrors the seeded Curve rule incl. Crypto.com's cancellation prefixes.
    protected val curveWithCancellations =
        PassThroughAccount(
            id = PassThroughAccountId(1),
            name = "Curve",
            conduitAccountName = "Curve",
            rules =
                listOf(
                    PassThroughRule(
                        detectionPattern = "(?i)^(?:Refund: |Refund reversal: |Cancellation: )?CRV\\*",
                        merchantPattern = """(?i)^(?:Refund: |Refund reversal: |Cancellation: )?CRV\*\s*(.+?)(?:\s{2,}.*)?$""",
                    ),
                ),
        )

    protected val columnsWithType =
        listOf(
            CsvColumn(CsvColumnId(Uuid.random()), 0, "Date"),
            CsvColumn(CsvColumnId(Uuid.random()), 1, "Description"),
            CsvColumn(CsvColumnId(Uuid.random()), 2, "Amount"),
            CsvColumn(CsvColumnId(Uuid.random()), 3, "Name"),
            CsvColumn(CsvColumnId(Uuid.random()), 4, "Type"),
        )

    protected fun createStrategyWithFallback(
        primaryColumn: String = "Name",
        fallbackColumns: List<String> = listOf("Type"),
    ): CsvImportStrategy {
        val now = Clock.System.now()
        return CsvImportStrategy(
            id = CsvImportStrategyId(Uuid.random()),
            name = "Strategy With Fallback",
            config =
                CsvStrategyConfig(
                    rules =
                        listOf(
                            StrategyRule.accounts(
                                AccountSide.TARGET,
                                listOf(
                                    AccountNaming(
                                        value =
                                            ValueExpr(
                                                listOf(primaryColumn) + fallbackColumns,
                                            ),
                                    ),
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

    protected val paxosAccount =
        Account(
            id = AccountId(4),
            name = "Paxos",
            openingDate = Clock.System.now(),
        )

    protected fun createStrategyWithRegex(
        rules: List<AccountNaming> =
            listOf(
                AccountNaming(value = ValueExpr(listOf("Name")), pattern = ".*paxos.*", name = "Paxos"),
            ),
        fallbackColumns: List<String> = listOf("Type"),
    ): CsvImportStrategy {
        val now = Clock.System.now()
        return CsvImportStrategy(
            id = CsvImportStrategyId(Uuid.random()),
            name = "Strategy With Regex",
            config =
                CsvStrategyConfig(
                    rules =
                        listOf(
                            StrategyRule.accounts(
                                AccountSide.TARGET,
                                rules + AccountNaming(value = ValueExpr(listOf("Name") + fallbackColumns)),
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

    protected fun accountMapping(
        id: Long,
        accountId: AccountId,
        strategyId: CsvImportStrategyId? = null,
    ): AccountMapping {
        val now = Clock.System.now()
        return AccountMapping(
            id = id,
            strategyId = strategyId,
            valuePattern = compileRegex(".*Amazoncouk.*", RegexOption.IGNORE_CASE),
            accountId = accountId,
            createdAt = now,
            updatedAt = now,
        )
    }

    protected fun passThroughMapper(
        strategy: CsvImportStrategy,
        existingAccounts: Map<String, Account>,
        accountMappings: List<AccountMapping> = emptyList(),
        historicalAccountNames: Map<String, AccountId> = emptyMap(),
    ) = TransferMapper(
        strategy = strategy,
        columns = columns,
        existingAccounts = existingAccounts,
        existingCurrencies = mapOf(testCurrencyId to testCurrency),
        existingCurrenciesByCode = mapOf(testCurrency.code.uppercase() to testCurrency),
        accountMappings = accountMappings,
        historicalAccountNames = historicalAccountNames,
        passThroughDetector = PassThroughDetector(listOf(curveWithCancellations)),
    )

    protected val amazonAccount = Account(id = AccountId(7), name = "Amazon", openingDate = Clock.System.now())

    protected val curveAccount = Account(id = AccountId(5), name = "Curve", openingDate = Clock.System.now())

    protected fun attributeMatchStrategy(): CsvImportStrategy {
        val base = createStrategy()
        return base.copy(
            config =
                base.config.copy(
                    rules =
                        listOf(
                            StrategyRule.accounts(
                                AccountSide.TARGET,
                                listOf(
                                    AccountNaming(
                                        value = ValueExpr(listOf("Payee")),
                                        trim = true,
                                        attributeTypeName = "card-last4",
                                    ),
                                    AccountNaming(value = ValueExpr(listOf("Payee")), trim = true),
                                ),
                            ),
                        ),
                ),
        )
    }

    protected fun cardLast4Matchers(accountId: AccountId): Map<String, AttributeAccountMatcher> =
        mapOf(
            "card-last4" to
                AttributeAccountMatcher.from(
                    listOf(
                        AccountAttribute(
                            id = 1,
                            accountId = accountId,
                            attributeType = AttributeType(id = AttributeTypeId(-8), name = "card-last4"),
                            value = "9999",
                        ),
                    ),
                ),
        )
}

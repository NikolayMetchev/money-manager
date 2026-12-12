package com.moneymanager.test.database

import com.moneymanager.csvimporter.TransferMapper
import com.moneymanager.csvimporter.runCsvImport
import com.moneymanager.database.di.DatabaseComponent
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.CsvImportStrategyId
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.csv.CsvImport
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
import com.moneymanager.importengineapi.createCsvStrategy
import kotlinx.coroutines.flow.first
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.uuid.Uuid

const val DUPLICATE_PAYEE_NAME = "Amazon.com"

class DuplicatePayeeCsvImport(
    val sourceAccountId: AccountId,
    val trueAccountId: AccountId,
    val csvImport: CsvImport,
    val strategy: CsvImportStrategy,
)

/**
 * Imports a two-row CSV whose payee "Amazon.com" auto-creates a duplicate account, while the
 * true account "Amazon" already exists.
 */
suspend fun DatabaseComponent.importCsvWithDuplicatePayee(): DuplicatePayeeCsvImport {
    val sourceAccountId =
        this.accountRepository.createAccount(
            Account(id = AccountId(0), name = "Card", openingDate = Clock.System.now()),
        )
    val trueAccountId =
        this.accountRepository.createAccount(
            Account(id = AccountId(0), name = "Amazon", openingDate = Clock.System.now()),
        )

    val headers = listOf("Date", "Description", "Amount", "Payee", "Local Amount")
    val csvImportId =
        this.csvImportRepository.createImport(
            fileName = "reimport_test.csv",
            headers = headers,
            rows =
                listOf(
                    listOf("15/12/2024", "Order 1", "-50.00", DUPLICATE_PAYEE_NAME, "-40.00"),
                    listOf("16/12/2024", "Order 2", "-25.00", DUPLICATE_PAYEE_NAME, "-20.00"),
                ),
            fileChecksum = "reimport_test_checksum",
            fileLastModified = Instant.fromEpochMilliseconds(1_700_000_000_000L),
        )
    val csvImport = this.csvImportRepository.getImport(csvImportId).first() ?: error("import not found")
    val rows = this.csvImportRepository.getImportRows(csvImportId, limit = 1000, offset = 0)

    val currencies = this.currencyRepository.getAllCurrencies().first()
    val gbp = currencies.first { it.code == "GBP" }
    val unsaved = createStrategy(sourceAccountId, gbp.id)
    // Saved, as the app's are: a re-import uses the strategy the file was last imported with.
    val strategy = unsaved.copy(id = importEngine.createCsvStrategy(unsaved))

    val mapper =
        TransferMapper(
            strategy = strategy,
            columns = csvImport.columns,
            existingAccounts =
                this.accountRepository
                    .getAllAccounts()
                    .first()
                    .associateBy { it.name },
            existingCurrencies = currencies.associateBy { it.id },
            existingCurrenciesByCode = currencies.associateBy { it.code.uppercase() },
            accountMappings = emptyList(),
            sourceAccountOverride = sourceAccountId,
        )
    runCsvImport(
        csvImport = csvImport,
        rows = rows,
        columns = csvImport.columns,
        strategy = strategy,
        basePrep = mapper.prepareImport(rows),
        selectedExistingAccounts = emptyMap(),
        selectedNewAccountNames = emptyMap(),
        selectedSourceAccountId = sourceAccountId,
        currencies = currencies,
        accountMappingRepository = this.accountMappingRepository,
        accountRepository = this.accountRepository,
        maintenance = this.maintenanceService,
        importEngine = importEngine,
    )

    return DuplicatePayeeCsvImport(sourceAccountId, trueAccountId, csvImport, strategy)
}

private fun createStrategy(
    sourceAccountId: AccountId,
    currencyId: CurrencyId,
): CsvImportStrategy {
    val now = Clock.System.now()
    return CsvImportStrategy(
        id = CsvImportStrategyId(Uuid.random()),
        name = "Reimport Test Strategy",
        config =
            CsvStrategyConfig(
                rules = listOf(StrategyRule.accounts(AccountSide.TARGET, listOf(AccountNaming(value = ValueExpr(listOf("Payee")))))),
                identificationColumns = setOf("Date", "Description", "Amount"),
                optionalColumns = setOf("Payee", "Local Amount"),
                fieldMappings =
                    mapOf(
                        TransferField.SOURCE_ACCOUNT to
                            HardCodedAccountMapping(
                                fieldType = TransferField.SOURCE_ACCOUNT,
                                accountId = sourceAccountId,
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
                                currencyId = currencyId,
                            ),
                    ),
            ),
        createdAt = now,
        updatedAt = now,
    )
}

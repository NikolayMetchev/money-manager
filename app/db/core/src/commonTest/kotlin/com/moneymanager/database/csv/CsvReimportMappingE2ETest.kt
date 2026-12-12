package com.moneymanager.database.csv

import com.moneymanager.csvimporter.BulkReimportResult
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.csv.ImportStatus
import com.moneymanager.domain.model.csvstrategy.AmountMode
import com.moneymanager.domain.model.csvstrategy.AmountParsingMapping
import com.moneymanager.domain.model.csvstrategy.CsvImportStrategy
import com.moneymanager.domain.model.csvstrategy.HardCodedCurrencyMapping
import com.moneymanager.domain.model.csvstrategy.TransferField
import com.moneymanager.importengineapi.createAccountMapping
import com.moneymanager.importengineapi.updateCsvStrategy
import com.moneymanager.regex.compileRegex
import com.moneymanager.test.database.DUPLICATE_PAYEE_NAME
import com.moneymanager.test.database.DbTest
import com.moneymanager.test.database.DuplicatePayeeCsvImport
import com.moneymanager.test.database.importCsvWithDuplicatePayee
import com.moneymanager.test.database.reimportFile
import com.moneymanager.test.database.reimports
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock

/**
 * CSV re-import after the strategy or a mapping changes: a CSV import creates a duplicate payee account; the user then
 * adds a global account mapping pointing its value at a pre-existing account; re-importing deletes what the file created
 * and imports it again, so its rows land on the true account and the emptied duplicate is deleted. A duplicate that
 * still holds other transactions stays.
 */
class CsvReimportMappingE2ETest : DbTest() {
    private suspend fun DuplicatePayeeCsvImport.duplicateAccountId(): AccountId? =
        repositories.accountRepository
            .getAllAccounts()
            .first()
            .firstOrNull { it.name == DUPLICATE_PAYEE_NAME }
            ?.id

    private suspend fun DuplicatePayeeCsvImport.reimport(strategy: CsvImportStrategy = this.strategy): BulkReimportResult {
        repositories.importEngine.updateCsvStrategy(strategy)
        return repositories.reimports().reimportFile(csvImport.id, accountId = sourceAccountId)
    }

    @Test
    fun `re-import moves the rows onto the mapped account and deletes the emptied duplicate`() =
        runDbTest {
            val fixture = repositories.importCsvWithDuplicatePayee()
            val duplicateId = fixture.duplicateAccountId() ?: error("duplicate account not created")
            assertEquals(2L, repositories.accountRepository.countTransfersByAccount(duplicateId))
            assertEquals(0L, repositories.accountRepository.countTransfersByAccount(fixture.trueAccountId))

            // The user notices the duplicate and adds a global mapping to the true account.
            repositories.importEngine.createAccountMapping(
                valuePattern = compileRegex("^Amazon\\.com$", RegexOption.IGNORE_CASE),
                accountId = fixture.trueAccountId,
            )

            val result = fixture.reimport()

            assertEquals(2, result.transfersCreated)
            assertEquals(1, result.emptyAccountsDeleted)
            assertEquals(2L, repositories.accountRepository.countTransfersByAccount(fixture.trueAccountId))
            assertNull(fixture.duplicateAccountId())
        }

    @Test
    fun `a duplicate still holding other transactions is kept`() =
        runDbTest {
            val fixture = repositories.importCsvWithDuplicatePayee()
            val duplicateId = fixture.duplicateAccountId() ?: error("duplicate account not created")

            val currencies = repositories.currencyRepository.getAllCurrencies().first()
            val gbp = currencies.first { it.code == "GBP" }
            repositories.transactionRepository.createTransfers(
                transfers =
                    listOf(
                        Transfer(
                            id = TransferId(0),
                            timestamp = Clock.System.now(),
                            description = "Between accounts",
                            sourceAccountId = duplicateId,
                            targetAccountId = fixture.trueAccountId,
                            amount = Money(1000, gbp),
                        ),
                    ),
                sources = listOf(Source.Manual),
            )

            repositories.importEngine.createAccountMapping(
                valuePattern = compileRegex("^Amazon\\.com$", RegexOption.IGNORE_CASE),
                accountId = fixture.trueAccountId,
            )

            val result = fixture.reimport()

            assertEquals(0, result.emptyAccountsDeleted)
            // The imported rows moved to the true account; the hand-made transfer keeps the duplicate.
            assertEquals(duplicateId, fixture.duplicateAccountId())
            assertEquals(1L, repositories.accountRepository.countTransfersByAccount(duplicateId))
            assertEquals(3L, repositories.accountRepository.countTransfersByAccount(fixture.trueAccountId))
        }

    @Test
    fun `re-import updates transfers in place with the changed amount and currency mappings`() =
        runDbTest {
            val fixture = repositories.importCsvWithDuplicatePayee()

            val rowsBefore = repositories.csvImportRepository.getImportRows(fixture.csvImport.id, limit = 1000, offset = 0)
            assertEquals(2, rowsBefore.mapNotNull { it.transferId }.size)

            // The user edits the strategy to read the amount from a different column in a different currency.
            val currencies = repositories.currencyRepository.getAllCurrencies().first()
            val usd = currencies.first { it.code == "USD" }
            val changedStrategy =
                fixture.strategy.copy(
                    config =
                        fixture.strategy.config.copy(
                            fieldMappings =
                                fixture.strategy.config.fieldMappings +
                                    mapOf(
                                        TransferField.AMOUNT to
                                            AmountParsingMapping(
                                                fieldType = TransferField.AMOUNT,
                                                mode = AmountMode.SINGLE_COLUMN,
                                                amountColumnName = "Local Amount",
                                            ),
                                        TransferField.CURRENCY to
                                            HardCodedCurrencyMapping(
                                                fieldType = TransferField.CURRENCY,
                                                currencyId = usd.id,
                                            ),
                                    ),
                        ),
                )

            val result = fixture.reimport(changedStrategy)
            // Each row is booked again on the transfer it had, updated where it stands (#1510).
            assertEquals(2, result.transfersCreated)
            assertEquals(
                rowsBefore.mapNotNull { it.transferId?.id }.toSet(),
                result.plan.updated
                    .map { it.after.id.id }
                    .toSet(),
            )

            val rowsAfter = repositories.csvImportRepository.getImportRows(fixture.csvImport.id, limit = 1000, offset = 0)
            assertTrue(rowsAfter.all { it.importStatus == ImportStatus.IMPORTED })
            val amounts =
                rowsAfter.mapNotNull { row ->
                    row.transferId?.let {
                        repositories.transactionRepository
                            .getTransactionById(it.id)
                            .first()
                            ?.amount
                    }
                }
            assertEquals(
                setOf(Money.fromDisplayValue("40.00", usd), Money.fromDisplayValue("20.00", usd)),
                amounts.toSet(),
            )

            // Re-importing again with the same strategy finds the file unchanged and writes nothing.
            val again = fixture.reimport(changedStrategy)
            assertEquals(1, again.filesUnchanged)
            assertEquals(0, again.transfersCreated)
        }
}

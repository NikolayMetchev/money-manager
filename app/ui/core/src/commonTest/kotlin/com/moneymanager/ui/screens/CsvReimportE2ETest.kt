@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import com.moneymanager.database.di.DatabaseComponent
import com.moneymanager.database.di.openDatabaseComponent
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Category
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.DbLocation
import com.moneymanager.domain.model.csv.CsvImport
import com.moneymanager.domain.strategy.CsvReferenceType
import com.moneymanager.domain.strategy.CsvResolution
import com.moneymanager.domain.strategy.CsvUnresolvedReference
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.presenter.error.ProvideSchemaAwareScope
import com.moneymanager.test.database.createTestDatabaseLocation
import com.moneymanager.test.database.createTestDatabaseManager
import com.moneymanager.test.database.deleteTestDatabase
import com.moneymanager.test.database.importCsvWithDuplicatePayee
import com.moneymanager.test.database.reimports
import com.moneymanager.ui.components.ReferenceResolutionRow
import com.moneymanager.ui.screens.csv.CsvImportDetailScreen
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.uuid.Uuid

/**
 * End-to-end test of CSV re-import against a real database: a CSV import creates a duplicate payee
 * account; the user then adds a global account mapping pointing its value at a pre-existing account;
 * re-importing deletes what the file created and imports it again, so its rows land on the true
 * account and the emptied duplicate is deleted. A duplicate that still holds other transactions stays.
 */
class CsvReimportE2ETest {
    private var testDbLocation: DbLocation? = null

    @AfterTest
    fun cleanup() {
        testDbLocation?.let { deleteTestDatabase(it) }
    }

    private class Fixture(
        val dc: DatabaseComponent,
        val importEngine: ImportEngine,
        val trueAccountId: AccountId,
        val csvImport: CsvImport,
    )

    /**
     * Imports a two-row CSV whose payee "Amazon.com" auto-creates a duplicate account, while the
     * true account "Amazon" already exists.
     */
    private suspend fun setUpImportedCsv(): Fixture {
        testDbLocation = createTestDatabaseLocation()
        val dc = openDatabaseComponent(createTestDatabaseManager().openDatabase(testDbLocation!!))
        val imported = dc.importCsvWithDuplicatePayee()
        return Fixture(dc, dc.importEngine, imported.trueAccountId, imported.csvImport)
    }

    @Test
    fun importedFileOffersApplyReimportAndUnimport() {
        val fixture = runBlocking { setUpImportedCsv() }
        val dc = fixture.dc
        val selectedImport = mutableStateOf(CsvImportId(Uuid.random()))
        runMoneyManagerComposeUiTest {
            setContent {
                MaterialTheme {
                    ProvideSchemaAwareScope {
                        CsvImportDetailScreen(
                            importId = selectedImport.value,
                            csvImportRepository = dc.csvImportRepository,
                            csvImportStrategyRepository = dc.csvImportStrategyRepository,
                            accountMappingRepository = dc.accountMappingRepository,
                            accountRepository = dc.accountRepository,
                            accountAttributeRepository = dc.accountAttributeRepository,
                            categoryRepository = dc.categoryRepository,
                            currencyRepository = dc.currencyRepository,
                            personRepository = dc.personRepository,
                            passThroughAccountRepository = dc.passThroughAccountRepository,
                            cryptoRepository = dc.cryptoRepository,
                            importDirectoryRepository = dc.importDirectoryRepository,
                            maintenance = dc.maintenanceService,
                            transferSourceRepository = dc.transferSourceRepository,
                            tradeRepository = dc.tradeRepository,
                            auditRepository = dc.auditRepository,
                            importEngine = fixture.importEngine,
                            reimports = dc.reimports(),
                            onBack = {},
                            onDeleted = {},
                        )
                    }
                }
            }

            waitUntilAtLeastOneExists(hasText("Import not found"), timeoutMillis = 15_000)
            runOnIdle { selectedImport.value = fixture.csvImport.id }
            waitUntilAtLeastOneExists(hasText("Apply Strategy") and isEnabled(), timeoutMillis = 15_000)
            onNodeWithText("Apply Strategy").performClick()
            onNodeWithText("Apply Import Strategy").assertExists()
            onNodeWithText("Cancel").performClick()

            onNodeWithText("Re-import").performClick()
            val reimportTitle = hasText("Re-import reimport_test.csv")
            waitUntilAtLeastOneExists(reimportTitle, timeoutMillis = 15_000)
            onNodeWithText("Cancel").performClick()
            waitUntilDoesNotExist(reimportTitle, timeoutMillis = 15_000)
            waitForIdle()

            val unimport = hasText("Unimport") and isEnabled()
            waitUntilAtLeastOneExists(unimport, timeoutMillis = 15_000)
            onNode(unimport).performClick()
            waitUntilAtLeastOneExists(hasText("Unimport reimport_test.csv?"), timeoutMillis = 15_000)
            val confirm = hasText("Unimport") and isEnabled() and hasAnyAncestor(isDialog())
            waitUntilAtLeastOneExists(confirm, timeoutMillis = 15_000)
            onNode(confirm).performClick()
            waitUntilAtLeastOneExists(
                hasText("Unimported reimport_test.csv: 2 transaction(s) deleted", substring = true),
                timeoutMillis = 15_000,
            )
        }
    }

    @Test
    fun resolvedReferencesShowTheExistingNames() {
        val fixture = runBlocking { setUpImportedCsv() }
        val dc = fixture.dc
        val account =
            runBlocking {
                dc.accountRepository
                    .getAllAccounts()
                    .first()
                    .first { it.id == fixture.trueAccountId }
            }
        val category = Category(id = 42L, name = "Household")
        val currency =
            runBlocking {
                dc.currencyRepository
                    .getAllCurrencies()
                    .first()
                    .first { it.code == "GBP" }
            }
        val mappings =
            listOf(
                CsvReferenceType.ACCOUNT to CsvResolution.MapToExisting(account.id.id),
                CsvReferenceType.CATEGORY to CsvResolution.MapToExisting(category.id),
                CsvReferenceType.CURRENCY to CsvResolution.MapToExistingCurrency(currency.id.id.toString()),
            )
        runMoneyManagerComposeUiTest {
            setContent {
                MaterialTheme {
                    Column {
                        mappings.forEach { [type, resolution] ->
                            ReferenceResolutionRow(
                                reference = CsvUnresolvedReference(type, "Imported reference", null),
                                resolution = resolution,
                                onResolutionChanged = {},
                                accounts = listOf(account),
                                categories = listOf(category),
                                currencies = listOf(currency),
                                categoryRepository = dc.categoryRepository,
                                personRepository = dc.personRepository,
                                enabled = true,
                            )
                        }
                    }
                }
            }
            onNodeWithText(account.name).assertExists()
            onNodeWithText(category.name).assertExists()
            onNodeWithText("${currency.code} - ${currency.name}").assertExists()
        }
    }
}

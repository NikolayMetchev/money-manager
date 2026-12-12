@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.screens

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import com.moneymanager.database.di.DatabaseComponent
import com.moneymanager.database.di.openDatabaseComponent
import com.moneymanager.database.di.toAppServices
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.DbLocation
import com.moneymanager.domain.model.PayslipLine
import com.moneymanager.presenter.error.ProvideSchemaAwareScope
import com.moneymanager.session.importDirectoryService
import com.moneymanager.test.database.applyStagedFile
import com.moneymanager.test.database.createTestDatabaseLocation
import com.moneymanager.test.database.createTestDatabaseManager
import com.moneymanager.test.database.deleteTestDatabase
import com.moneymanager.test.database.installBuiltInCsvStrategies
import com.moneymanager.test.database.reimports
import com.moneymanager.test.database.stageGarbledPdf
import com.moneymanager.ui.screens.csv.CsvImportDetailScreen
import com.moneymanager.ui.screens.payslips.PdfManualEntry
import com.moneymanager.ui.screens.payslips.PdfManualEntryRecorder
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

/** The screens around typing a PDF in by hand; `PdfManualEntryRecorderTest` covers the recording itself. */
class PdfManualEntryScreensTest {
    private var location: DbLocation? = null

    @AfterTest
    fun cleanup() {
        location?.let { deleteTestDatabase(it) }
    }

    private fun DatabaseComponent.recorder() =
        PdfManualEntryRecorder(csvImportRepository, accountRepository, tradeRepository, maintenanceService, importEngine)

    private suspend fun open(installStrategies: Boolean): DatabaseComponent {
        val db = createTestDatabaseLocation().also { location = it }
        val component = openDatabaseComponent(createTestDatabaseManager().openDatabase(db))
        if (installStrategies) component.installBuiltInCsvStrategies()
        return component
    }

    @Test
    fun `the manual entry dialog reads the file then records what is typed`() {
        runMoneyManagerComposeUiTest {
            val component = runBlocking { open(installStrategies = true) }
            val id = runBlocking { component.stageGarbledPdf() }
            var saved = false
            setContent {
                PdfManualEntry(
                    importId = id,
                    csvImportRepository = component.csvImportRepository,
                    transactionRepository = component.transactionRepository,
                    onDismiss = {},
                    onSaved = { saved = true },
                    record = { lines -> component.recorder().record(id, lines) { component.applyStagedFile(it) } },
                )
            }

            waitUntilAtLeastOneExists(hasTestTag("manual-entry-save"))
            onNodeWithTag("payslip-employer").performTextReplacement("ACME WIDGETS LIMITED")
            onNodeWithTag("payslip-employee-number").performTextReplacement("4711")
            onNodeWithTag("payslip-earning-amount").performTextReplacement("1000.00")
            onNodeWithTag("manual-entry-save").performClick()
            waitUntil(timeoutMillis = 30_000) { saved }

            assertTrue(runBlocking { component.csvImportRepository.isPdfTypedByHand(id) })
        }
    }

    @Test
    fun `the manual entry dialog says when the file is gone`() {
        runMoneyManagerComposeUiTest {
            val component = runBlocking { open(installStrategies = false) }
            setContent {
                PdfManualEntry(
                    importId = CsvImportId(Uuid.random()),
                    csvImportRepository = component.csvImportRepository,
                    transactionRepository = component.transactionRepository,
                    onDismiss = {},
                    onSaved = {},
                    record = {},
                )
            }

            waitUntilAtLeastOneExists(hasText("This file is gone"))
        }
    }

    @Test
    fun `the file screen offers manual entry for a PDF and says when it was typed`() {
        runMoneyManagerComposeUiTest {
            val dc = runBlocking { open(installStrategies = true) }
            val id = runBlocking { dc.stageGarbledPdf() }
            setContent {
                MaterialTheme {
                    ProvideSchemaAwareScope {
                        CsvImportDetailScreen(
                            importId = id,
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
                            importEngine = dc.importEngine,
                            reimports = dc.reimports(),
                            onBack = {},
                            onDeleted = {},
                            manualEntry = { _, _ -> Text("manual entry is open") },
                        )
                    }
                }
            }

            waitUntilAtLeastOneExists(hasTestTag("manual-entry-button"))
            onNodeWithTag("manual-entry-button").performClick()
            waitUntilAtLeastOneExists(hasText("manual entry is open"))
        }
    }

    @Test
    fun `the shared host records what is typed and imports the file`() {
        runMoneyManagerComposeUiTest {
            val dc = runBlocking { open(installStrategies = true) }
            val id = runBlocking { dc.stageGarbledPdf() }
            val services = dc.toAppServices(dc.importEngine)
            var saved = false
            setContent {
                PdfManualEntryHost(
                    importId = id,
                    own = null,
                    initial = null,
                    onDismiss = {},
                    onSaved = { saved = true },
                    csvImportRepository = dc.csvImportRepository,
                    transactionRepository = dc.transactionRepository,
                    accountRepository = dc.accountRepository,
                    tradeRepository = dc.tradeRepository,
                    maintenance = dc.maintenanceService,
                    importEngine = dc.importEngine,
                    importDirectoryService = services.importDirectoryService(null, Mutex()),
                )
            }

            waitUntilAtLeastOneExists(hasTestTag("manual-entry-save"))
            onNodeWithTag("payslip-employer").performTextReplacement("ACME WIDGETS LIMITED")
            onNodeWithTag("payslip-employee-number").performTextReplacement("4711")
            onNodeWithTag("payslip-earning-amount").performTextReplacement("1000.00")
            onNodeWithTag("manual-entry-save").performClick()
            waitUntil(timeoutMillis = 30_000) { saved }

            assertEquals(1, runBlocking { dc.transactionRepository.getPayslipTransfers().first() }.count { it.line == PayslipLine.GROSS })
        }
    }
}

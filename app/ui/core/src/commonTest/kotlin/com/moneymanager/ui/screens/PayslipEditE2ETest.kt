package com.moneymanager.ui.screens

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.builtin.UkPayslipStrategies
import com.moneymanager.csvimporter.PdfRowAssembler
import com.moneymanager.csvimporter.bulkApplyCsv
import com.moneymanager.database.DatabaseManager
import com.moneymanager.database.di.DatabaseComponent
import com.moneymanager.database.di.openDatabaseComponent
import com.moneymanager.domain.model.AppVersion
import com.moneymanager.domain.model.DbLocation
import com.moneymanager.domain.model.PayslipLine
import com.moneymanager.domain.model.csv.PdfImportSource
import com.moneymanager.domain.model.csv.PdfTextLine
import com.moneymanager.importengineapi.CsvImportMutation
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.createPdfImport
import com.moneymanager.test.database.createTestDatabaseLocation
import com.moneymanager.test.database.createTestDatabaseManager
import com.moneymanager.test.database.deleteTestDatabase
import com.moneymanager.test.database.installBuiltInCsvStrategies
import com.moneymanager.ui.screens.payslips.stageManualPayslip
import com.moneymanager.ui.test.MoneyManagerTestApp
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

/**
 * Editing the only payslip from the Payslips tab, against a real database: the list empties while it is replaced, and
 * the form still finishes the save and closes.
 */
@OptIn(ExperimentalTestApi::class)
class PayslipEditE2ETest {
    private var testDbLocation: DbLocation? = null

    @AfterTest
    fun cleanup() {
        testDbLocation?.let { deleteTestDatabase(it) }
    }

    @Test
    fun editingATypedCopyOpensTheStoredPdfBesideTheForm() {
        runMoneyManagerComposeUiTest {
            val location = createTestDatabaseLocation().also { testDbLocation = it }
            val databaseManager = createTestDatabaseManager()
            runBlocking {
                val component = openDatabaseComponent(databaseManager.openDatabase(location))
                component.installBuiltInCsvStrategies()
                // The original scan is stored and ignored; the payslip was booked from a typed copy without it.
                val lines = listOf(PdfTextLine(1, 1, "scan"))
                val staged = PdfRowAssembler.rawLines(lines)
                val pdf =
                    component.importEngine.createPdfImport(
                        fileName = "2024-06-28.pdf",
                        headers = staged.headers,
                        rows = staged.rows,
                        fileChecksum = "sha-of-the-scan",
                        fileLastModified = Instant.parse("2024-07-01T09:00:00Z"),
                        pdf = PdfImportSource("%PDF-1.4 stand-in".encodeToByteArray(), lines),
                    )
                component.importEngine.import(ImportBatch(csvImportMutations = listOf(CsvImportMutation.SetIgnored(pdf, ignored = true))))
                val typed =
                    stageManualPayslip(
                        component.importEngine,
                        UkPayslipStrategies.ManualPayslip(
                            employer = "ACME WIDGETS LIMITED",
                            employeeNumber = "4711",
                            payDate = LocalDate(2024, 6, 28),
                            periodKind = "Week",
                            periodNumber = 12,
                            earnings = listOf(UkPayslipStrategies.ManualItem("Salary", BigDecimal("1000.00"))),
                            deductions = listOf(UkPayslipStrategies.ManualItem("Tax (Code 1257L W1)", BigDecimal("150.00"))),
                        ),
                    )
                val result =
                    bulkApplyCsv(
                        imports = listOf(component.csvImportRepository.getImport(typed).first()!!),
                        sourceAccountOverride = null,
                        strategies = component.csvImportStrategyRepository.getAllStrategies().first(),
                        currencies = component.currencyRepository.getAllCurrencies().first(),
                        accountMappingRepository = component.accountMappingRepository,
                        accountRepository = component.accountRepository,
                        csvImportRepository = component.csvImportRepository,
                        maintenance = component.maintenanceService,
                        importEngine = component.importEngine,
                        onProgress = { },
                        cryptoRepository = component.cryptoRepository,
                        tradeRepository = component.tradeRepository,
                    )
                assertEquals(1, result.filesImported)
            }

            setContent {
                MoneyManagerTestApp(
                    databaseManager = PayslipEditTestDatabaseManager(databaseManager, location),
                    appVersion = AppVersion("1.0.0-test"),
                )
            }

            waitUntilAtLeastOneExists(hasText("Your Accounts"), timeoutMillis = 20000)
            onNodeWithText("Imports", useUnmergedTree = true).performClick()
            waitUntilAtLeastOneExists(hasText("Payslips"), timeoutMillis = 15000)
            onNodeWithText("Payslips", useUnmergedTree = true).performClick()
            waitUntilAtLeastOneExists(hasTestTag("payslip-edit"), timeoutMillis = 15000)
            onNodeWithTag("payslip-edit").performClick()

            // The manual entry (the PDF beside the form), not the plain form.
            waitUntilAtLeastOneExists(hasTestTag("manual-entry-save"), timeoutMillis = 15000)
        }
    }

    @Test
    fun clickingAPayslipInTheP60OpensItOnThePayslipsTab() {
        runMoneyManagerComposeUiTest {
            val location = createTestDatabaseLocation().also { testDbLocation = it }
            val databaseManager = createTestDatabaseManager()
            runBlocking {
                val component = openDatabaseComponent(databaseManager.openDatabase(location))
                component.installBuiltInCsvStrategies()
                val staged =
                    stageManualPayslip(
                        component.importEngine,
                        UkPayslipStrategies.ManualPayslip(
                            employer = "ACME WIDGETS LIMITED",
                            employeeNumber = "4711",
                            payDate = LocalDate(2024, 6, 28),
                            periodKind = "Week",
                            periodNumber = 12,
                            earnings = listOf(UkPayslipStrategies.ManualItem("Salary", BigDecimal("1000.00"))),
                            deductions = listOf(UkPayslipStrategies.ManualItem("Tax (Code 1257L W1)", BigDecimal("150.00"))),
                        ),
                    )
                val result =
                    bulkApplyCsv(
                        imports = listOf(component.csvImportRepository.getImport(staged).first()!!),
                        sourceAccountOverride = null,
                        strategies = component.csvImportStrategyRepository.getAllStrategies().first(),
                        currencies = component.currencyRepository.getAllCurrencies().first(),
                        accountMappingRepository = component.accountMappingRepository,
                        accountRepository = component.accountRepository,
                        csvImportRepository = component.csvImportRepository,
                        maintenance = component.maintenanceService,
                        importEngine = component.importEngine,
                        onProgress = { },
                        cryptoRepository = component.cryptoRepository,
                        tradeRepository = component.tradeRepository,
                    )
                assertEquals(1, result.filesImported)
            }

            setContent {
                MoneyManagerTestApp(
                    databaseManager = PayslipEditTestDatabaseManager(databaseManager, location),
                    appVersion = AppVersion("1.0.0-test"),
                )
            }

            waitUntilAtLeastOneExists(hasText("Your Accounts"), timeoutMillis = 20000)
            onNodeWithText("Imports", useUnmergedTree = true).performClick()
            waitUntilAtLeastOneExists(hasText("P60"), timeoutMillis = 15000)
            onNodeWithText("P60", useUnmergedTree = true).performClick()
            waitUntilAtLeastOneExists(hasTestTag("p60-payslip"), timeoutMillis = 15000)
            onAllNodesWithTag("p60-payslip")[0].performScrollTo().performClick()

            // The payslip itself, on the Payslips tab.
            waitUntilAtLeastOneExists(hasTestTag("payslip-edit"), timeoutMillis = 15000)
        }
    }

    @Test
    fun savingAnEditedPayslipClosesTheForm() {
        runMoneyManagerComposeUiTest {
            val location = createTestDatabaseLocation().also { testDbLocation = it }
            val databaseManager = createTestDatabaseManager()
            lateinit var component: DatabaseComponent
            runBlocking {
                component = openDatabaseComponent(databaseManager.openDatabase(location))
                component.installBuiltInCsvStrategies()
                // Printed with a line twice, as some payslips are.
                val staged =
                    stageManualPayslip(
                        component.importEngine,
                        UkPayslipStrategies.ManualPayslip(
                            employer = "ACME WIDGETS LIMITED",
                            employeeNumber = "4711",
                            payDate = LocalDate(2024, 6, 28),
                            periodKind = "Week",
                            periodNumber = 12,
                            earnings = listOf(UkPayslipStrategies.ManualItem("Salary", BigDecimal("1000.00"))),
                            deductions =
                                listOf(
                                    UkPayslipStrategies.ManualItem("Tax (Code 1257L W1)", BigDecimal("150.00")),
                                    UkPayslipStrategies.ManualItem("Tax (Code 1257L W1)", BigDecimal("150.00")),
                                ),
                        ),
                    )
                val result =
                    bulkApplyCsv(
                        imports = listOf(component.csvImportRepository.getImport(staged).first()!!),
                        sourceAccountOverride = null,
                        strategies = component.csvImportStrategyRepository.getAllStrategies().first(),
                        currencies = component.currencyRepository.getAllCurrencies().first(),
                        accountMappingRepository = component.accountMappingRepository,
                        accountRepository = component.accountRepository,
                        csvImportRepository = component.csvImportRepository,
                        maintenance = component.maintenanceService,
                        importEngine = component.importEngine,
                        onProgress = { },
                        cryptoRepository = component.cryptoRepository,
                        tradeRepository = component.tradeRepository,
                    )
                assertEquals(1, result.filesImported)
            }

            setContent {
                MoneyManagerTestApp(
                    databaseManager = PayslipEditTestDatabaseManager(databaseManager, location),
                    appVersion = AppVersion("1.0.0-test"),
                )
            }

            waitUntilAtLeastOneExists(hasText("Your Accounts"), timeoutMillis = 20000)
            onNodeWithText("Imports", useUnmergedTree = true).performClick()
            waitUntilAtLeastOneExists(hasText("Payslips"), timeoutMillis = 15000)
            onNodeWithText("Payslips", useUnmergedTree = true).performClick()
            waitUntilAtLeastOneExists(hasTestTag("payslip-edit"), timeoutMillis = 15000)
            onNodeWithTag("payslip-edit").performClick()
            waitUntilAtLeastOneExists(hasTestTag("payslip-save"), timeoutMillis = 10000)
            assertEquals(2, onAllNodesWithTag("payslip-deduction-label").fetchSemanticsNodes().size)
            // The earning has the first Remove, the two deductions the next two.
            onAllNodesWithContentDescription("Remove")[2].performClick()
            onNodeWithTag("payslip-save").performClick()

            waitUntilDoesNotExist(hasTestTag("payslip-save"), timeoutMillis = 20000)
            waitForIdle()
            runBlocking {
                val lines = component.transactionRepository.getPayslipTransfers().first()
                val files =
                    component.csvImportRepository
                        .getAllImports()
                        .first()
                        .map { it.originalFileName to it.ignored }
                assertEquals(1, lines.count { it.line == PayslipLine.DEDUCTION }, "lines $lines")
                // The typed payslip it replaced stays, ignored: its records' history still names it.
                assertEquals(
                    setOf(
                        "2024-06-28 ACME WIDGETS LIMITED (filled in).pdf" to true,
                        "2024-06-28 ACME WIDGETS LIMITED (edited).pdf" to false,
                    ),
                    files.toSet(),
                )
            }
        }
    }
}

private class PayslipEditTestDatabaseManager(
    private val databaseManager: DatabaseManager,
    private val testLocation: DbLocation,
) : DatabaseManager by databaseManager {
    override fun getDefaultLocation(): DbLocation = testLocation
}

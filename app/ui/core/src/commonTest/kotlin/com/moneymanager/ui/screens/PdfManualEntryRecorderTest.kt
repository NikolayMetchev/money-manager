package com.moneymanager.ui.screens

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.builtin.UkPayslipStrategies
import com.moneymanager.csvimporter.PdfRowAssembler
import com.moneymanager.csvimporter.bulkApplyCsv
import com.moneymanager.database.di.DatabaseComponent
import com.moneymanager.database.di.openDatabaseComponent
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.DbLocation
import com.moneymanager.domain.model.PayslipLine
import com.moneymanager.domain.model.csv.CsvImport
import com.moneymanager.domain.model.csv.PdfImportSource
import com.moneymanager.domain.model.csv.PdfTextLine
import com.moneymanager.importengineapi.createPdfImport
import com.moneymanager.test.database.createTestDatabaseLocation
import com.moneymanager.test.database.createTestDatabaseManager
import com.moneymanager.test.database.deleteTestDatabase
import com.moneymanager.test.database.installBuiltInCsvStrategies
import com.moneymanager.ui.screens.payslips.PdfManualEntryRecorder
import com.moneymanager.ui.screens.payslips.TypedImportEditException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/** What a person types for a PDF the parser got wrong lands on that same PDF, and the file is imported. */
class PdfManualEntryRecorderTest {
    private var location: DbLocation? = null
    private val pdfBytes = "%PDF-1.4 stand-in".encodeToByteArray()
    private val garbled = listOf("Pay Dav 2B/O6/2O24", "ACME WIDGETS LTD   Tax Mon th 3", "Basic Pay   IOOO.OO")

    @AfterTest
    fun cleanup() {
        location?.let { deleteTestDatabase(it) }
    }

    private fun payslip(salary: String) =
        UkPayslipStrategies.ManualPayslip(
            employer = "ACME WIDGETS LIMITED",
            employeeNumber = "4711",
            payDate = LocalDate(2024, 6, 28),
            periodKind = "Month",
            periodNumber = 3,
            earnings = listOf(UkPayslipStrategies.ManualItem("Salary", BigDecimal(salary))),
            deductions = listOf(UkPayslipStrategies.ManualItem("Tax (Code 1257L M1)", BigDecimal("150.00"))),
        )

    private suspend fun DatabaseComponent.stageGarbled(): CsvImportId {
        val lines = garbled.mapIndexed { index, text -> PdfTextLine(1, index + 1, text) }
        val staged = PdfRowAssembler.rawLines(lines)
        return importEngine.createPdfImport(
            fileName = "scan.pdf",
            headers = staged.headers,
            rows = staged.rows,
            fileChecksum = "sha-of-the-scan",
            fileLastModified = Instant.parse("2024-07-01T09:00:00Z"),
            pdf = PdfImportSource(pdfBytes, lines),
        )
    }

    private fun DatabaseComponent.recorder() =
        PdfManualEntryRecorder(csvImportRepository, accountRepository, tradeRepository, maintenanceService, importEngine)

    private suspend fun DatabaseComponent.apply(file: CsvImport): Boolean =
        bulkApplyCsv(
            imports = listOf(file),
            sourceAccountOverride = null,
            strategies = csvImportStrategyRepository.getAllStrategies().first(),
            currencies = currencyRepository.getAllCurrencies().first(),
            accountMappingRepository = accountMappingRepository,
            accountRepository = accountRepository,
            csvImportRepository = csvImportRepository,
            maintenance = maintenanceService,
            importEngine = importEngine,
            onProgress = { },
            cryptoRepository = cryptoRepository,
            tradeRepository = tradeRepository,
        ).filesImported == 1

    private suspend fun open(installStrategies: Boolean): DatabaseComponent {
        val db = createTestDatabaseLocation().also { location = it }
        val component = openDatabaseComponent(createTestDatabaseManager().openDatabase(db))
        if (installStrategies) component.installBuiltInCsvStrategies()
        return component
    }

    @Test
    fun `typing a garbled PDF records it against the same file and imports it`() =
        runBlocking {
            val component = open(installStrategies = true)
            val id = component.stageGarbled()

            component.recorder().record(id, UkPayslipStrategies.manualPayslipLines(payslip("1000.00"))) { component.apply(it) }

            val file = assertNotNull(component.csvImportRepository.getImport(id).first())
            assertEquals("sha-of-the-scan", file.fileChecksum)
            assertNotNull(file.lastAppliedAt)
            assertFalse(file.ignored)
            val source = assertNotNull(component.csvImportRepository.getPdfSource(id))
            assertContentEquals(pdfBytes, source.fileBytes)
            assertTrue(source.typedByHand)
            assertTrue(source.lines.any { it.text.contains("Filled in by hand") })
            assertTrue(component.csvImportRepository.isPdfTypedByHand(id))
            val lines = component.transactionRepository.getPayslipTransfers().first()
            assertEquals("ACME WIDGETS LIMITED #4711", lines.first().employment)
            assertEquals(1, lines.count { it.line == PayslipLine.GROSS })
            assertEquals(
                1,
                component.csvImportRepository
                    .getAllImports()
                    .first()
                    .size,
            )
        }

    @Test
    fun `typing it again replaces what the file booked`() =
        runBlocking {
            val component = open(installStrategies = true)
            val id = component.stageGarbled()
            val recorder = component.recorder()
            recorder.record(id, UkPayslipStrategies.manualPayslipLines(payslip("1000.00"))) { component.apply(it) }

            recorder.record(id, UkPayslipStrategies.manualPayslipLines(payslip("2000.00"))) { component.apply(it) }

            val gross =
                component.transactionRepository
                    .getPayslipTransfers()
                    .first()
                    .single { it.line == PayslipLine.GROSS }
            assertEquals(0, gross.amount.toDisplayValue().compareTo(BigDecimal("2000")))
            assertEquals(
                1,
                component.csvImportRepository
                    .getAllImports()
                    .first()
                    .size,
            )
        }

    @Test
    fun `a document no strategy imports leaves the file as it was`() =
        runBlocking {
            val component = open(installStrategies = false)
            val id = component.stageGarbled()

            assertFailsWith<TypedImportEditException> {
                component.recorder().record(id, UkPayslipStrategies.manualPayslipLines(payslip("1000.00"))) { component.apply(it) }
            }

            val file = assertNotNull(component.csvImportRepository.getImport(id).first())
            assertNull(file.lastAppliedAt)
            assertFalse(file.ignored)
            val source = assertNotNull(component.csvImportRepository.getPdfSource(id))
            assertEquals(garbled, source.lines.map { it.text })
            assertFalse(source.typedByHand)
            assertContentEquals(pdfBytes, source.fileBytes)
        }
}

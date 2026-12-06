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
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.builtin.UkPayslipStrategies
import com.moneymanager.csvimporter.PdfRowAssembler
import com.moneymanager.csvimporter.bulkApplyCsv
import com.moneymanager.database.di.DatabaseComponent
import com.moneymanager.database.di.openDatabaseComponent
import com.moneymanager.database.di.toAppServices
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.DbLocation
import com.moneymanager.domain.model.PayslipLine
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.csv.CsvImport
import com.moneymanager.domain.model.csv.PdfImportSource
import com.moneymanager.domain.model.csv.PdfTextLine
import com.moneymanager.importengineapi.CsvImportMutation
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.importengineapi.ImportResult
import com.moneymanager.importengineapi.createPdfImport
import com.moneymanager.presenter.error.ProvideSchemaAwareScope
import com.moneymanager.reconciliation.Payslip
import com.moneymanager.reconciliation.TaxYearP60
import com.moneymanager.session.importDirectoryService
import com.moneymanager.tasks.Progress
import com.moneymanager.test.database.createTestDatabaseLocation
import com.moneymanager.test.database.createTestDatabaseManager
import com.moneymanager.test.database.deleteTestDatabase
import com.moneymanager.test.database.installBuiltInCsvStrategies
import com.moneymanager.test.database.reimports
import com.moneymanager.ui.screens.csv.CsvImportDetailScreen
import com.moneymanager.ui.screens.payslips.PdfEditTarget
import com.moneymanager.ui.screens.payslips.PdfManualEntry
import com.moneymanager.ui.screens.payslips.PdfManualEntryRecorder
import com.moneymanager.ui.screens.payslips.TypedImportEditException
import com.moneymanager.ui.screens.payslips.findPdfEditTarget
import com.moneymanager.ui.screens.payslips.isDescribedBy
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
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
import kotlin.uuid.Uuid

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

    private suspend fun DatabaseComponent.stageGarbled(fileName: String = "scan.pdf"): CsvImportId {
        val lines = garbled.mapIndexed { index, text -> PdfTextLine(1, index + 1, text) }
        val staged = PdfRowAssembler.rawLines(lines)
        return importEngine.createPdfImport(
            fileName = fileName,
            headers = staged.headers,
            rows = staged.rows,
            fileChecksum = "sha-of-the-scan",
            fileLastModified = Instant.parse("2024-07-01T09:00:00Z"),
            pdf = PdfImportSource(pdfBytes, lines),
        )
    }

    private fun DatabaseComponent.recorder() =
        PdfManualEntryRecorder(csvImportRepository, accountRepository, tradeRepository, maintenanceService, importEngine)

    private suspend fun DatabaseComponent.apply(
        file: CsvImport,
        engine: ImportEngine = importEngine,
    ): Boolean =
        bulkApplyCsv(
            imports = listOf(file),
            sourceAccountOverride = null,
            strategies = csvImportStrategyRepository.getAllStrategies().first(),
            currencies = currencyRepository.getAllCurrencies().first(),
            accountMappingRepository = accountMappingRepository,
            accountRepository = accountRepository,
            csvImportRepository = csvImportRepository,
            maintenance = maintenanceService,
            importEngine = engine,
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
    fun `a typed copy is replaced by the entry recorded against the PDF it came from`() =
        runBlocking {
            val component = open(installStrategies = true)
            val pdf = component.stageGarbled()
            component.importEngine.import(
                ImportBatch(csvImportMutations = listOf(CsvImportMutation.SetIgnored(pdf, ignored = true))),
            )
            val typedLines =
                UkPayslipStrategies.manualPayslipLines(payslip("1000.00")).mapIndexed { index, text -> PdfTextLine(1, index + 1, text) }
            val staged = PdfRowAssembler.rawLines(typedLines)
            val copy =
                component.importEngine.createPdfImport(
                    fileName = "scan (edited).pdf",
                    headers = staged.headers,
                    rows = staged.rows,
                    fileChecksum = "filled-in:1",
                    fileLastModified = Instant.parse("2024-07-02T09:00:00Z"),
                    pdf = PdfImportSource(ByteArray(0), typedLines, typedByHand = true),
                )
            assertTrue(component.apply(assertNotNull(component.csvImportRepository.getImport(copy).first())))

            component.recorder().record(pdf, UkPayslipStrategies.manualPayslipLines(payslip("2000.00")), supersedes = copy) {
                component.apply(it)
            }

            val gross =
                component.transactionRepository
                    .getPayslipTransfers()
                    .first()
                    .single { it.line == PayslipLine.GROSS }
            assertEquals(0, gross.amount.toDisplayValue().compareTo(BigDecimal("2000")))
            assertNotNull(
                component.csvImportRepository
                    .getImport(pdf)
                    .first()
                    ?.lastAppliedAt,
            )
            assertTrue(assertNotNull(component.csvImportRepository.getImport(copy).first()).ignored)
        }

    private suspend fun DatabaseComponent.stageTypedCopy(): CsvImportId {
        val typedLines =
            UkPayslipStrategies.manualPayslipLines(payslip("1000.00")).mapIndexed { index, text -> PdfTextLine(1, index + 1, text) }
        val staged = PdfRowAssembler.rawLines(typedLines)
        return importEngine.createPdfImport(
            fileName = "scan (edited).pdf",
            headers = staged.headers,
            rows = staged.rows,
            fileChecksum = "filled-in:copy",
            fileLastModified = Instant.parse("2024-07-02T09:00:00Z"),
            pdf = PdfImportSource(ByteArray(0), typedLines, typedByHand = true),
        )
    }

    private fun DatabaseComponent.fileOf(id: CsvImportId): suspend () -> CsvImport =
        { checkNotNull(csvImportRepository.getImport(id).first()) }

    @Test
    fun `the PDF of a typed copy is found and a PDF its own file holds is used as it is`() =
        runBlocking {
            val component = open(installStrategies = false)
            val pdf = component.stageGarbled()
            val copy = component.stageTypedCopy()
            val own = emptySet<TransferId>()

            val own1 = findPdfEditTarget(component.csvImportRepository, own, component.fileOf(pdf)) { _, _ -> false }
            val replaced = findPdfEditTarget(component.csvImportRepository, own, component.fileOf(copy)) { _, _ -> true }
            val unknown = findPdfEditTarget(component.csvImportRepository, own, component.fileOf(copy)) { _, _ -> false }
            val noFile =
                findPdfEditTarget(component.csvImportRepository, own, { throw TypedImportEditException("no file") }) { _, _ -> true }

            assertEquals(PdfEditTarget(pdf, own).importId, own1?.importId)
            assertNull(own1?.supersedes)
            assertEquals(pdf, replaced?.importId)
            assertEquals(copy, replaced?.supersedes)
            assertNull(unknown)
            assertNull(noFile)
        }

    @Test
    fun `a payslip is described by a PDF named for its pay day and employment`() =
        runBlocking {
            val component = open(installStrategies = false)
            val named = checkNotNull(component.csvImportRepository.getImport(component.stageGarbled("2024-06-28.pdf")).first())
            val payslip = Payslip("ACME WIDGETS LIMITED #4711", LocalDate(2024, 6, 28), null, emptyList())
            val p60 = TaxYearP60("ACME WIDGETS LIMITED #4711", 2023, emptyList(), emptyList(), emptyList(), emptyList())
            val lines = listOf(PdfTextLine(1, 1, "P60 End of Year Certificate 2023-24"), PdfTextLine(1, 2, "ACME WIDGETS LIMITED #4711"))

            assertTrue(payslip.isDescribedBy(named, emptyList()))
            assertFalse(payslip.copy(payDate = LocalDate(2024, 6, 29)).isDescribedBy(named, emptyList()))
            val dated = listOf(PdfTextLine(1, 1, "Pay Day 29/06/2024"), PdfTextLine(1, 2, "ACME WIDGETS LIMITED #4711"))
            assertFalse(payslip.isDescribedBy(named, lines))
            assertFalse(payslip.isDescribedBy(named, dated))
            assertTrue(p60.isDescribedBy(lines))
            assertFalse(p60.copy(taxYear = 2022).isDescribedBy(lines))
        }

    @Test
    fun `an entry in place of a copy that holds more than the document is refused`() =
        runBlocking {
            val component = open(installStrategies = true)
            val pdf = component.stageGarbled()
            val copy = component.stageTypedCopy()
            assertTrue(component.apply(component.fileOf(copy)()))

            assertFailsWith<TypedImportEditException> {
                component.recorder().record(pdf, listOf("x"), own = emptySet(), supersedes = copy) { true }
            }
            assertFailsWith<TypedImportEditException> {
                component.recorder().record(pdf, listOf("x"), supersedes = CsvImportId(Uuid.random())) { true }
            }

            assertFalse(assertNotNull(component.csvImportRepository.getImport(copy).first()).ignored)
        }

    @Test
    fun `a failed entry keeps an ignored copy ignored`() =
        runBlocking {
            val component = open(installStrategies = true)
            val pdf = component.stageGarbled()
            val copy = component.stageTypedCopy()
            component.importEngine.import(ImportBatch(csvImportMutations = listOf(CsvImportMutation.SetIgnored(copy, ignored = true))))

            assertFailsWith<TypedImportEditException> {
                component.recorder().record(pdf, listOf("x"), supersedes = copy) { false }
            }

            assertTrue(assertNotNull(component.csvImportRepository.getImport(copy).first()).ignored)
        }

    @Test
    fun `a failed entry in place of a typed copy books the copy again`() =
        runBlocking {
            val component = open(installStrategies = true)
            val pdf = component.stageGarbled()
            val copy = component.stageTypedCopy()
            assertTrue(component.apply(component.fileOf(copy)()))

            assertFailsWith<TypedImportEditException> {
                component.recorder().record(pdf, UkPayslipStrategies.manualPayslipLines(payslip("2000.00")), supersedes = copy) { file ->
                    file.id == copy && component.apply(file)
                }
            }

            assertNotNull(
                component.csvImportRepository
                    .getImport(copy)
                    .first()
                    ?.lastAppliedAt,
            )
            assertFalse(assertNotNull(component.csvImportRepository.getImport(copy).first()).ignored)
            assertNull(
                component.csvImportRepository
                    .getImport(pdf)
                    .first()
                    ?.lastAppliedAt,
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
    fun `typing it again matches the database once rather than on each side of the import`() =
        runBlocking {
            val component = open(installStrategies = true)
            val id = component.stageGarbled()
            component.recorder().record(id, UkPayslipStrategies.manualPayslipLines(payslip("1000.00"))) { component.apply(it) }
            var matches = 0
            // Every match reads every stored record, so it is the cost of a save.
            val counting =
                object : ImportEngine by component.importEngine {
                    override suspend fun import(
                        batch: ImportBatch,
                        onProgress: (suspend (Progress) -> Unit)?,
                        batchSize: Int,
                    ): ImportResult {
                        if (batch.syncMatches) matches++
                        return component.importEngine.import(batch, onProgress, batchSize)
                    }
                }
            val recorder =
                PdfManualEntryRecorder(
                    component.csvImportRepository,
                    component.accountRepository,
                    component.tradeRepository,
                    component.maintenanceService,
                    counting,
                )

            recorder.record(id, UkPayslipStrategies.manualPayslipLines(payslip("2000.00"))) { component.apply(it, counting) }

            assertEquals(1, matches)
            val gross =
                component.transactionRepository
                    .getPayslipTransfers()
                    .first()
                    .single { it.line == PayslipLine.GROSS }
            assertEquals(0, gross.amount.toDisplayValue().compareTo(BigDecimal("2000")))
        }

    @Test
    fun `a restore that does not import again says the booking was lost`() =
        runBlocking {
            val component = open(installStrategies = true)
            val id = component.stageGarbled()
            val recorder = component.recorder()
            recorder.record(id, UkPayslipStrategies.manualPayslipLines(payslip("1000.00"))) { component.apply(it) }

            val failure =
                assertFailsWith<TypedImportEditException> {
                    recorder.record(id, UkPayslipStrategies.manualPayslipLines(payslip("2000.00"))) { false }
                }

            assertTrue(failure.message.orEmpty().contains("couldn't be restored"), failure.message)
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

    @Test
    fun `the manual entry dialog reads the file then records what is typed`() {
        runMoneyManagerComposeUiTest {
            val component = runBlocking { open(installStrategies = true) }
            val id = runBlocking { component.stageGarbled() }
            var saved = false
            setContent {
                PdfManualEntry(
                    importId = id,
                    csvImportRepository = component.csvImportRepository,
                    transactionRepository = component.transactionRepository,
                    onDismiss = {},
                    onSaved = { saved = true },
                    record = { lines -> component.recorder().record(id, lines) { component.apply(it) } },
                )
            }

            waitUntilAtLeastOneExists(hasTestTag("manual-entry-save"))
            onNodeWithTag("payslip-employer").performTextReplacement("ACME WIDGETS LIMITED")
            onNodeWithTag("payslip-employee-number").performTextReplacement("4711")
            onNodeWithTag("payslip-pay-day").performTextReplacement("2024-06-28")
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
            val id = runBlocking { dc.stageGarbled() }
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
            val id = runBlocking { dc.stageGarbled() }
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
            onNodeWithTag("payslip-pay-day").performTextReplacement("2024-06-28")
            onNodeWithTag("payslip-earning-amount").performTextReplacement("1000.00")
            onNodeWithTag("manual-entry-save").performClick()
            waitUntil(timeoutMillis = 30_000) { saved }

            assertEquals(1, runBlocking { dc.transactionRepository.getPayslipTransfers().first() }.count { it.line == PayslipLine.GROSS })
        }
    }
}

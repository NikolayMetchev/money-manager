package com.moneymanager.test.database

import com.moneymanager.csvimporter.PdfRowAssembler
import com.moneymanager.csvimporter.bulkApplyCsv
import com.moneymanager.database.di.DatabaseComponent
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.csv.CsvImport
import com.moneymanager.domain.model.csv.PdfImportSource
import com.moneymanager.domain.model.csv.PdfTextLine
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.importengineapi.createPdfImport
import kotlinx.coroutines.flow.first
import kotlin.time.Instant

/** A payslip as a bad scan reads: nothing any strategy can import. */
val garbledPdfLines = listOf("Pay Dav 2B/O6/2O24", "ACME WIDGETS LTD   Tax Mon th 3", "Basic Pay   IOOO.OO")

val garbledPdfBytes: ByteArray get() = "%PDF-1.4 stand-in".encodeToByteArray()

suspend fun DatabaseComponent.stageGarbledPdf(fileName: String = "scan.pdf"): CsvImportId {
    val lines = garbledPdfLines.mapIndexed { index, text -> PdfTextLine(1, index + 1, text) }
    val staged = PdfRowAssembler.rawLines(lines)
    return importEngine.createPdfImport(
        fileName = fileName,
        headers = staged.headers,
        rows = staged.rows,
        fileChecksum = "sha-of-the-scan",
        fileLastModified = Instant.parse("2024-07-01T09:00:00Z"),
        pdf = PdfImportSource(garbledPdfBytes, lines),
    )
}

/** Imports one staged file with the installed strategies, true when it was imported. */
suspend fun DatabaseComponent.applyStagedFile(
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

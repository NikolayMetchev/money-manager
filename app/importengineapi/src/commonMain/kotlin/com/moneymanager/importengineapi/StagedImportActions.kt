package com.moneymanager.importengineapi

import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.csv.PdfImportSource
import com.moneymanager.domain.model.csv.SqliteImportFile
import kotlin.time.Instant

/*
 * Convenience ImportEngine extensions mirroring the config/staging/session/settings write repositories,
 * each building a one-item ImportBatch. Callers use these instead of injecting the corresponding write
 * repository, keeping the engine the sole writer. Each create reads its generated id back from the
 * result map under a per-call read-back key derived from the input.
 */

// region Observation decisions

suspend fun ImportEngine.createCsvImport(
    fileName: String,
    headers: List<String>,
    rows: List<List<String>>,
    fileChecksum: String,
    fileLastModified: Instant,
    sqlite: SqliteImportFile? = null,
): CsvImportId =
    requireNotNull(
        import(
            ImportBatch(
                csvImportMutations =
                    listOf(
                        CsvImportMutation.Create(fileName, fileName, headers, rows, fileChecksum, fileLastModified, sqlite = sqlite),
                    ),
            ),
        ).createdCsvImportIds[fileName],
    )

/**
 * Stages an Excel worksheet exactly like [createCsvImport], additionally storing the raw workbook
 * [xlsxBytes] and the [xlsxWorksheetName] [headers]/[rows] were parsed from, so the sheet can be
 * re-extracted later if a different worksheet is selected. The caller (JVM-side, via the injected
 * `XlsxParser`) has already parsed the sheet into the same headers/rows shape a CSV file would produce.
 */
suspend fun ImportEngine.createXlsxImport(
    fileName: String,
    headers: List<String>,
    rows: List<List<String>>,
    fileChecksum: String,
    fileLastModified: Instant,
    xlsxBytes: ByteArray,
    xlsxWorksheetName: String,
): CsvImportId =
    requireNotNull(
        import(
            ImportBatch(
                csvImportMutations =
                    listOf(
                        CsvImportMutation.Create(
                            fileName,
                            fileName,
                            headers,
                            rows,
                            fileChecksum,
                            fileLastModified,
                            xlsxBytes,
                            xlsxWorksheetName,
                        ),
                    ),
            ),
        ).createdCsvImportIds[fileName],
    )

/**
 * Stages a PDF exactly like [createCsvImport], additionally storing the file and the text [PdfImportSource.lines]
 * read from it. [headers]/[rows] are those lines (see `PdfRowAssembler`) until a strategy restages them through
 * [CsvImportMutation.Restage].
 */
suspend fun ImportEngine.createPdfImport(
    fileName: String,
    headers: List<String>,
    rows: List<List<String>>,
    fileChecksum: String,
    fileLastModified: Instant,
    pdf: PdfImportSource,
): CsvImportId =
    requireNotNull(
        import(
            ImportBatch(
                csvImportMutations =
                    listOf(CsvImportMutation.Create(fileName, fileName, headers, rows, fileChecksum, fileLastModified, pdf = pdf)),
            ),
        ).createdCsvImportIds[fileName],
    )

suspend fun ImportEngine.deleteCsvImport(id: CsvImportId) {
    import(ImportBatch(csvImportMutations = listOf(CsvImportMutation.Delete(id))))
}

suspend fun ImportEngine.renameCsvImport(
    id: CsvImportId,
    fileName: String,
) {
    import(ImportBatch(csvImportMutations = listOf(CsvImportMutation.Rename(id, fileName))))
}

suspend fun ImportEngine.setCsvImportIgnored(
    id: CsvImportId,
    ignored: Boolean,
) {
    import(ImportBatch(csvImportMutations = listOf(CsvImportMutation.SetIgnored(id, ignored))))
}

/** Applies several CSV staging write-backs (status/error/application) in one batch. */
suspend fun ImportEngine.applyCsvImportMutations(mutations: List<CsvImportMutation>) {
    if (mutations.isNotEmpty()) import(ImportBatch(csvImportMutations = mutations))
}

suspend fun ImportEngine.setDefaultCurrency(id: CurrencyId) {
    import(ImportBatch(settings = ImportSettings(defaultCurrencyId = id)))
}

suspend fun ImportEngine.setDefaultLocation(code: String?) {
    import(ImportBatch(settings = ImportSettings(defaultLocation = DefaultLocation(code))))
}

suspend fun ImportEngine.setSetupWizardCompleted(completed: Boolean) {
    import(ImportBatch(settings = ImportSettings(setupWizardCompleted = completed)))
}

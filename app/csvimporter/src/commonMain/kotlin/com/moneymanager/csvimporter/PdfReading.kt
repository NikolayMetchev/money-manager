package com.moneymanager.csvimporter

import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.csv.PdfImportSource
import com.moneymanager.domain.model.csv.PdfTextLine
import com.moneymanager.domain.model.csvstrategy.CsvImportStrategy
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.importengineapi.createPdfImport
import com.moneymanager.pdf.PdfLine
import com.moneymanager.pdf.createPdfTextExtractor
import com.moneymanager.pdf.extractLines
import kotlin.time.Instant

/**
 * The PDF in [bytes] as it is staged: the file and its text lines. Throws `PdfUnsupportedPlatformException` where
 * pdfium can't load, and `PdfParseException` for a file pdfium can't open.
 */
suspend fun readPdf(
    bytes: ByteArray,
    fileName: String = "",
    strategies: List<CsvImportStrategy> = emptyList(),
): PdfImportSource {
    val matches: ((List<PdfLine>) -> Boolean)? =
        if (strategies.isEmpty()) {
            null
        } else {
            { lines -> strategies.selectForPdf(fileName, lines.toStagedLines()) != null }
        }
    val lines = createPdfTextExtractor().extractLines(bytes, matches)
    return PdfImportSource(bytes, lines.toStagedLines())
}

private fun List<PdfLine>.toStagedLines(): List<PdfTextLine> = map { PdfTextLine(it.page, it.number, it.text) }

/**
 * Stages the PDF in [bytes] as a CSV import: its text lines, one raw row each, until a strategy's line rules
 * assemble them ([PdfRowAssembler]). The one way a PDF is staged, from an import folder or a picked file. Throws
 * as [readPdf] does: `PdfUnsupportedPlatformException` where pdfium can't load, which the scanner records as a
 * per-file failure and the Import PDF button shows.
 */
suspend fun ImportEngine.stagePdfImport(
    fileName: String,
    bytes: ByteArray,
    fileChecksum: String,
    fileLastModified: Instant,
    strategies: List<CsvImportStrategy> = emptyList(),
): CsvImportId {
    val pdf = readPdf(bytes, fileName, strategies)
    val staged = PdfRowAssembler.rawLines(pdf.lines)
    return createPdfImport(
        fileName = fileName,
        headers = staged.headers,
        rows = staged.rows,
        fileChecksum = fileChecksum,
        fileLastModified = fileLastModified,
        pdf = pdf,
    )
}

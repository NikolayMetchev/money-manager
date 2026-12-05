package com.moneymanager.ui.screens.payslips

import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.csv.CsvImport
import com.moneymanager.domain.model.csv.PdfTextLine
import com.moneymanager.domain.repository.CsvImportReadRepository
import com.moneymanager.reconciliation.Payslip
import com.moneymanager.reconciliation.TaxYearP60
import kotlinx.coroutines.flow.first

/**
 * The PDF an imported payslip or P60 came from: editing it opens the PDF beside the form and records the edit against
 * that file ([importId]) rather than as a separate typed document. [own] is every transfer the document booked, which
 * is all the file may hold for it to be edited that way. [supersedes] is the typed copy of the document that booked it
 * when the PDF itself isn't what did (an earlier edit typed it without the file): it is replaced by the PDF's entry.
 */
class PdfEditTarget(
    val importId: CsvImportId,
    val own: Set<TransferId>,
    val supersedes: CsvImportId? = null,
)

/**
 * The PDF to open for a payslip or P60 whose transfers are [own]: the file it was imported from when that holds the PDF,
 * else the PDF that [describes] it (a document typed in place of its file has no bytes, but the file is still stored,
 * usually ignored), else null: no PDF is known for it. [ownFile] finds the file the document was imported from, and
 * fails with [TypedImportEditException] when it can't.
 */
suspend fun findPdfEditTarget(
    csvImportRepository: CsvImportReadRepository,
    own: Set<TransferId>,
    ownFile: suspend () -> CsvImport,
    describes: (CsvImport, List<PdfTextLine>) -> Boolean,
): PdfEditTarget? {
    val imported =
        try {
            ownFile()
        } catch (expected: TypedImportEditException) {
            null
        }
    // A document with no file behind it (typed in the transaction dialog) has nothing to replace a PDF with.
    if (imported == null) return null
    if (hasPdf(csvImportRepository, imported.id)) return PdfEditTarget(imported.id, own)
    for (id in csvImportRepository.getPdfImportIds()) {
        if (id != imported.id && isUnbookedPdfThat(csvImportRepository, id, describes)) {
            return PdfEditTarget(id, own, supersedes = imported.id)
        }
    }
    return null
}

// A PDF that is imported for something else is left alone: only one nothing books is taken over.
private suspend fun isUnbookedPdfThat(
    csvImportRepository: CsvImportReadRepository,
    id: CsvImportId,
    describes: (CsvImport, List<PdfTextLine>) -> Boolean,
): Boolean {
    if (!hasPdf(csvImportRepository, id)) return false
    val file = csvImportRepository.getImport(id).first()
    val lines = csvImportRepository.getPdfLines(id)
    return file != null && file.lastAppliedAt == null && lines != null && describes(file, lines)
}

private suspend fun hasPdf(
    csvImportRepository: CsvImportReadRepository,
    id: CsvImportId,
): Boolean = csvImportRepository.getPdfFile(id)?.isNotEmpty() == true

/** Whether a stored PDF [file], read as [lines], is this payslip's: it names its pay day (or is named for it) and its employment. */
fun Payslip.isDescribedBy(
    file: CsvImport,
    lines: List<PdfTextLine>,
): Boolean {
    val hints = documentHints(lines, listOf(employment))
    val employed = hints.employment == null || hints.employment == employment
    // What the text says decides; the file name only stands in where the text names no kind or no pay day.
    val kindFits = hints.kind != DocumentKind.P60
    val dated = if (hints.payDate != null) hints.payDate == payDate else payDate.toString() in file.originalFileName
    return employed && kindFits && dated
}

/** Whether a stored PDF [file], read as [lines], is this tax year's P60. */
fun TaxYearP60.isDescribedBy(
    file: CsvImport,
    lines: List<PdfTextLine>,
): Boolean {
    val hints = documentHints(lines, listOf(employment))
    return hints.kind == DocumentKind.P60 && hints.taxYear == taxYear && (hints.employment == null || hints.employment == employment)
}

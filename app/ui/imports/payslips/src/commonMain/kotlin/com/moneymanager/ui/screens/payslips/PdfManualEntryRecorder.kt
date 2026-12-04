package com.moneymanager.ui.screens.payslips

import com.moneymanager.csvimporter.PdfRowAssembler
import com.moneymanager.csvimporter.executeCsvUnimport
import com.moneymanager.csvimporter.planCsvUnimport
import com.moneymanager.domain.Maintenance
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.csv.CsvImport
import com.moneymanager.domain.model.csv.PdfImportSource
import com.moneymanager.domain.model.csv.PdfTextLine
import com.moneymanager.domain.repository.AccountReadRepository
import com.moneymanager.domain.repository.CsvImportReadRepository
import com.moneymanager.domain.repository.TradeReadRepository
import com.moneymanager.importengineapi.CsvImportMutation
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.ImportEngine
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

private fun refuse(message: String): Nothing = throw TypedImportEditException(message)

/**
 * Records what a person typed for a PDF payslip or P60 against that PDF: the file keeps its id, checksum and bytes, its
 * text lines become the typed ones (flagged `typedByHand`), and it is imported as any file of those lines is, so it
 * matches and breaks down as a payslip or P60 read from the file would. Whatever the file had imported is replaced.
 */
class PdfManualEntryRecorder(
    private val csvImportRepository: CsvImportReadRepository,
    private val accountRepository: AccountReadRepository,
    private val tradeRepository: TradeReadRepository,
    private val maintenance: Maintenance,
    private val importEngine: ImportEngine,
) {
    /**
     * Replaces the lines of the PDF [importId] with [texts] and has [applyFile] import it, returning whether it did.
     * [own], when given, is every transfer the file is expected to hold (an edit of one imported payslip): a file that
     * booked more is refused rather than losing the rest. If the file isn't imported, it is put back as it was: its
     * read lines, imported again if it had been imported, ignored again if it had been ignored.
     */
    suspend fun record(
        importId: CsvImportId,
        texts: List<String>,
        own: Set<TransferId>? = null,
        applyFile: suspend (CsvImport) -> Boolean,
    ) {
        val file = csvImportRepository.getImport(importId).first() ?: refuse("This file is gone")
        val original = csvImportRepository.getPdfSource(importId) ?: refuse("This isn't a PDF import")
        val wasApplied = file.lastAppliedAt != null
        if (wasApplied) {
            val plan = planCsvUnimport(importId, csvImportRepository)
            if (own != null && !own.containsAll(plan.transferIds)) {
                refuse("${file.originalFileName} holds more than this document, so it can't be edited here")
            }
            executeCsvUnimport(plan, accountRepository, tradeRepository, maintenance, importEngine)
        }
        var recorded = false
        try {
            restage(file, original.fileBytes, texts.mapIndexed { index, text -> PdfTextLine(1, index + 1, text) }, typedByHand = true)
            importEngine.import(ImportBatch(csvImportMutations = listOf(CsvImportMutation.SetIgnored(importId, ignored = false))))
            val staged = checkNotNull(csvImportRepository.getImport(importId).first())
            recorded = applyFile(staged)
            if (!recorded) {
                refuse("The document wasn't imported: install the UK Payslips or UK P60 strategy from the catalog and save it again.")
            }
        } finally {
            if (!recorded) {
                withContext(NonCancellable) {
                    restage(file, original.fileBytes, original.lines, typedByHand = original.typedByHand)
                    if (wasApplied) {
                        importEngine.import(
                            ImportBatch(csvImportMutations = listOf(CsvImportMutation.SetIgnored(importId, ignored = false))),
                        )
                        applyFile(checkNotNull(csvImportRepository.getImport(importId).first()))
                    } else {
                        importEngine.import(
                            ImportBatch(csvImportMutations = listOf(CsvImportMutation.SetIgnored(importId, ignored = file.ignored))),
                        )
                    }
                }
            }
        }
    }

    // The file's lines as raw rows again, so the strategy assembles them afresh; its checksum and times stay, which is
    // what keeps a folder from staging it a second time.
    private suspend fun restage(
        file: CsvImport,
        bytes: ByteArray,
        lines: List<PdfTextLine>,
        typedByHand: Boolean,
    ) {
        val staged = PdfRowAssembler.rawLines(lines)
        importEngine.import(
            ImportBatch(
                csvImportMutations =
                    listOf(
                        CsvImportMutation.Repopulate(
                            id = file.id,
                            headers = staged.headers,
                            rows = staged.rows,
                            fileChecksum = file.fileChecksum,
                            fileLastModified = file.fileLastModified,
                            pdf = PdfImportSource(bytes, lines, typedByHand = typedByHand),
                        ),
                    ),
            ),
        )
    }
}

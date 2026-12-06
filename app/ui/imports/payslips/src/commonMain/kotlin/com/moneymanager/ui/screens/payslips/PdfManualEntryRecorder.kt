package com.moneymanager.ui.screens.payslips

import com.moneymanager.csvimporter.CsvUnimportPlan
import com.moneymanager.csvimporter.PdfRowAssembler
import com.moneymanager.csvimporter.deleteEmptyAccountsOf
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
     * [supersedes] is a typed copy of the document (a file without the PDF) that is unimported and ignored first, and booked again if
     * the entry fails. [own], when given, is every transfer the file is expected to hold (an edit of one imported payslip): a file that
     * booked more is refused rather than losing the rest. If the file isn't imported, it is put back as it was: its
     * read lines, imported again if it had been imported, ignored again if it had been ignored.
     */
    suspend fun record(
        importId: CsvImportId,
        texts: List<String>,
        own: Set<TransferId>? = null,
        supersedes: CsvImportId? = null,
        applyFile: suspend (CsvImport) -> Boolean,
    ) {
        val file = csvImportRepository.getImport(importId).first() ?: refuse("This file is gone")
        if (supersedes != null) {
            recordInPlaceOf(supersedes, importId, texts, own, applyFile)
            return
        }
        val original = csvImportRepository.getPdfSource(importId) ?: refuse("This isn't a PDF import")
        val plan = file.lastAppliedAt?.let { planCsvUnimport(importId, csvImportRepository) }
        if (plan != null && own != null && !own.containsAll(plan.transferIds)) {
            refuse("${file.originalFileName} holds more than this document, so it can't be edited here")
        }
        // Everything from the unimport on can fail part way, and every way it can leaves the file put back as it was.
        val attempt = runCatching { replace(file, original, texts, plan, applyFile) }
        if (attempt.isSuccess) return
        val restored = withContext(NonCancellable) { restore(file, original, wasApplied = plan != null, applyFile) }
        if (!restored) {
            val cause = attempt.exceptionOrNull()?.message ?: "Cancelled"
            refuse("$cause. The original booking couldn't be restored: re-import ${file.originalFileName}.")
        }
        attempt.getOrThrow()
    }

    // The typed copy [old] of a document is unimported and ignored, then the PDF [importId] records the entry in its place. If that
    // fails the copy is booked again.
    private suspend fun recordInPlaceOf(
        old: CsvImportId,
        importId: CsvImportId,
        texts: List<String>,
        own: Set<TransferId>?,
        applyFile: suspend (CsvImport) -> Boolean,
    ) {
        val copy = csvImportRepository.getImport(old).first() ?: refuse("The typed copy of this document is gone")
        val plan = copy.lastAppliedAt?.let { planCsvUnimport(old, csvImportRepository) }
        if (plan != null && own != null && !own.containsAll(plan.transferIds)) {
            refuse("${copy.originalFileName} holds more than this document, so it can't be edited here")
        }
        var unimported = false
        val attempt =
            runCatching {
                if (plan != null) executeCsvUnimport(plan, accountRepository, tradeRepository, maintenance, importEngine)
                unimported = plan != null
                importEngine.import(ImportBatch(csvImportMutations = listOf(CsvImportMutation.SetIgnored(old, ignored = true))))
                record(importId, texts, own, applyFile = applyFile)
            }
        if (attempt.isSuccess) return
        val restored = withContext(NonCancellable) { runCatching { restoreCopy(copy, unimported, applyFile) } }
        // The entry's own failure is what the person needs to read, unless the copy couldn't be put back.
        restored.exceptionOrNull()?.let { throw it }
        attempt.getOrThrow()
    }

    // The typed copy as it was: booked again if the attempt unimported it, and ignored again if it had been ignored, even
    // when booking it again fails.
    private suspend fun restoreCopy(
        copy: CsvImport,
        unimported: Boolean,
        applyFile: suspend (CsvImport) -> Boolean,
    ) {
        try {
            unignore(copy.id)
            if (unimported) {
                val booked = applyFile(checkNotNull(csvImportRepository.getImport(copy.id).first()))
                val failedRows = csvImportRepository.getImport(copy.id).first()?.errorCount ?: 0
                if (!booked || failedRows > 0) {
                    refuse("The original document couldn't be restored: re-import ${copy.originalFileName}.")
                }
            }
        } finally {
            if (copy.ignored) {
                importEngine.import(ImportBatch(csvImportMutations = listOf(CsvImportMutation.SetIgnored(copy.id, ignored = true))))
            }
        }
    }

    private suspend fun replace(
        file: CsvImport,
        original: PdfImportSource,
        texts: List<String>,
        plan: CsvUnimportPlan?,
        applyFile: suspend (CsvImport) -> Boolean,
    ) {
        // The import below matches every stored record, so the unimport leaves its own match (and the empty accounts, which
        // wait for one) to it: each match reads the whole database. A failure from here on is put right by [restore], which
        // matches as it unimports or imports again.
        if (plan != null) {
            executeCsvUnimport(
                plan,
                accountRepository,
                tradeRepository,
                maintenance,
                importEngine,
                refreshViews = false,
                syncMatches = false,
            )
        }
        restage(file, original.fileBytes, texts.mapIndexed { index, text -> PdfTextLine(1, index + 1, text) }, typedByHand = true)
        unignore(file.id)
        val imported = applyFile(checkNotNull(csvImportRepository.getImport(file.id).first()))
        if (!imported) {
            refuse("The document wasn't imported: install the UK Payslips or UK P60 strategy from the catalog and save it again.")
        }
        val failedRows = csvImportRepository.getImport(file.id).first()?.errorCount ?: 0
        if (failedRows > 0) refuse("$failedRows lines of the document couldn't be imported: check its amounts and save it again.")
        if (plan != null) deleteEmptyAccountsOf(plan, accountRepository, tradeRepository, importEngine)
    }

    // The file as it was: what the failed attempt booked is unimported, its read lines are staged again, and it is imported
    // again if it had been imported, ignored again if it had been ignored. Whether the original booking is back.
    private suspend fun restore(
        file: CsvImport,
        original: PdfImportSource,
        wasApplied: Boolean,
        applyFile: suspend (CsvImport) -> Boolean,
    ): Boolean {
        val attempted = csvImportRepository.getImport(file.id).first()
        if (attempted?.lastAppliedAt != null) {
            executeCsvUnimport(planCsvUnimport(file.id, csvImportRepository), accountRepository, tradeRepository, maintenance, importEngine)
        }
        restage(file, original.fileBytes, original.lines, typedByHand = original.typedByHand)
        return if (wasApplied) {
            unignore(file.id)
            applyFile(checkNotNull(csvImportRepository.getImport(file.id).first()))
        } else {
            importEngine.import(
                ImportBatch(csvImportMutations = listOf(CsvImportMutation.SetIgnored(file.id, ignored = file.ignored))),
            )
            true
        }
    }

    private suspend fun unignore(id: CsvImportId) {
        importEngine.import(ImportBatch(csvImportMutations = listOf(CsvImportMutation.SetIgnored(id, ignored = false))))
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

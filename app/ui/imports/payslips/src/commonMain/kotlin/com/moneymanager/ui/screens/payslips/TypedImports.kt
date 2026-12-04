package com.moneymanager.ui.screens.payslips

import com.moneymanager.csvimporter.PdfRowAssembler
import com.moneymanager.csvimporter.executeCsvUnimport
import com.moneymanager.csvimporter.planCsvUnimport
import com.moneymanager.domain.Maintenance
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.csv.CsvImport
import com.moneymanager.domain.model.csv.PdfImportSource
import com.moneymanager.domain.model.csv.PdfTextLine
import com.moneymanager.domain.repository.AccountReadRepository
import com.moneymanager.domain.repository.CsvImportReadRepository
import com.moneymanager.domain.repository.TradeReadRepository
import com.moneymanager.domain.repository.TransferSourceReadRepository
import com.moneymanager.importengineapi.CsvImportMutation
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.importengineapi.createPdfImport
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import kotlin.uuid.Uuid

// A typed document's checksum: what tells it from a PDF's.
private const val TYPED_CHECKSUM_PREFIX = "filled-in:"

/**
 * Stages [texts] as the lines of a PDF a person typed (no PDF bytes), so the strategy that reads such lines imports it
 * like a real one. Returns the staged import.
 */
internal suspend fun stageTypedPdf(
    importEngine: ImportEngine,
    fileName: String,
    texts: List<String>,
): CsvImportId {
    val lines = texts.mapIndexed { index, text -> PdfTextLine(1, index + 1, text) }
    val staged = PdfRowAssembler.rawLines(lines)
    return importEngine.createPdfImport(
        fileName = fileName,
        headers = staged.headers,
        rows = staged.rows,
        // Unique, as no file stands behind it: a document typed twice the same, or an edit undone, is still saved.
        fileChecksum = TYPED_CHECKSUM_PREFIX + Uuid.random(),
        fileLastModified = Clock.System.now(),
        pdf = PdfImportSource(ByteArray(0), lines, typedByHand = true),
    )
}

/** Why an imported payslip or P60 can't be edited, said to the person editing it. */
class TypedImportEditException(
    message: String,
) : Exception(message)

private fun refuse(message: String): Nothing = throw TypedImportEditException(message)

/** Replaces an imported document (a payslip, a P60) with the one a person edited it into. */
internal class TypedImportEditor(
    private val transferSourceRepository: TransferSourceReadRepository,
    private val csvImportRepository: CsvImportReadRepository,
    private val accountRepository: AccountReadRepository,
    private val tradeRepository: TradeReadRepository,
    private val maintenance: Maintenance,
    private val importEngine: ImportEngine,
) {
    /** The file the transfer [anchor] of a [what] was imported from. */
    suspend fun fileOf(
        what: String,
        anchor: TransferId?,
    ): CsvImport {
        val importId =
            transferSourceRepository
                .getSourcesForTransaction(anchor ?: refuse("This $what has no line to find its file by"))
                .sortedBy { it.revisionId }
                .map { it.source }
                .filterIsInstance<Source.File>()
                .firstOrNull()
                ?.importId ?: refuse("This $what wasn't imported from a file")
        return csvImportRepository.getImport(importId).first() ?: refuse("This $what's file is gone")
    }

    /**
     * Unimports the file the transfer [anchor] came from and then [importTyped] books the edit. [own] is every transfer
     * of the [what] being replaced: the file is refused when it holds more. If the edit isn't imported, the file is
     * imported again as it was, and left ignored otherwise so it can be restored.
     */
    suspend fun replace(
        what: String,
        anchor: TransferId?,
        own: Set<TransferId>,
        importTyped: suspend () -> Unit,
        reimport: suspend (CsvImport) -> Unit,
    ) {
        val file = fileOf(what, anchor)
        val importId = file.id
        val plan = planCsvUnimport(importId, csvImportRepository)
        if (!own.containsAll(plan.transferIds)) {
            refuse("${file.originalFileName} holds more than this $what, so it can't be edited here")
        }
        executeCsvUnimport(plan, accountRepository, tradeRepository, maintenance, importEngine)
        var replaced = false
        try {
            importTyped()
            replaced = true
        } finally {
            if (!replaced) {
                withContext(NonCancellable) {
                    importEngine.import(ImportBatch(csvImportMutations = listOf(CsvImportMutation.SetIgnored(importId, ignored = false))))
                    reimport(checkNotNull(csvImportRepository.getImport(importId).first()))
                }
            }
        }
    }
}

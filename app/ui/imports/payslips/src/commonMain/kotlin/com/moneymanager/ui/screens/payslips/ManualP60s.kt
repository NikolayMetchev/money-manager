package com.moneymanager.ui.screens.payslips

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.builtin.UkP60Strategies
import com.moneymanager.builtin.UkP60Strategies.ManualP60
import com.moneymanager.domain.Maintenance
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.csv.CsvImport
import com.moneymanager.domain.repository.AccountReadRepository
import com.moneymanager.domain.repository.CsvImportReadRepository
import com.moneymanager.domain.repository.TradeReadRepository
import com.moneymanager.domain.repository.TransferSourceReadRepository
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.reconciliation.P60Draft
import com.moneymanager.reconciliation.P60Figure
import com.moneymanager.reconciliation.TaxYearP60

private fun BigDecimal?.orZero(): BigDecimal = this ?: BigDecimal.ZERO

private fun manualP60Of(
    employment: String,
    taxYear: Int,
    taxCode: String,
    niLetter: String,
    niBands: String,
    figure: (P60Figure) -> Money?,
): ManualP60 {
    val [employer, employeeNumber] = splitEmployment(employment)
    val bands = niBands.split('/').map { it.trim().toLongOrNull() ?: 0L } + listOf(0L, 0L, 0L)
    return ManualP60(
        employer = employer,
        employeeNumber = employeeNumber,
        taxYear = taxYear,
        taxCode = taxCode,
        niLetter = niLetter.ifBlank { DEFAULT_NI_LETTER },
        niBands = Triple(bands[0], bands[1], bands[2]),
        pay = figure(P60Figure.PAY)?.toDisplayValue().orZero(),
        tax = figure(P60Figure.TAX)?.toDisplayValue().orZero(),
        employeeNi = figure(P60Figure.NATIONAL_INSURANCE)?.toDisplayValue().orZero(),
        studentLoan = figure(P60Figure.STUDENT_LOAN)?.toDisplayValue().orZero(),
        postgraduateLoan = figure(P60Figure.POSTGRADUATE_LOAN)?.toDisplayValue().orZero(),
    )
}

private const val DEFAULT_NI_LETTER = "A"

/** [year]'s P60 as the form edits it: its own figures. Null when the year has no P60. */
internal fun draftOf(year: TaxYearP60): ManualP60? =
    if (year.p60.isEmpty()) {
        null
    } else {
        manualP60Of(year.employment, year.taxYear, year.taxCode, year.niLetter, year.niBands) { figure ->
            year.figures.firstOrNull { it.figure == figure }?.p60
        }
    }

/** The P60 a person starts from for a year with none: [draft], what the year's payslips add up to. */
internal fun draftFrom(draft: P60Draft): ManualP60 =
    manualP60Of(draft.employment, draft.taxYear, draft.taxCode, draft.niLetter, draft.niBands) { draft.figures[it] }

/**
 * Stages [p60] as a PDF import of the lines UK P60 reads (no PDF bytes: a person typed it), so applying it books it like
 * any P60. Returns the staged import.
 */
suspend fun stageManualP60(
    importEngine: ImportEngine,
    p60: ManualP60,
    edited: Boolean = false,
): CsvImportId =
    stageTypedPdf(
        importEngine,
        fileName = "${taxYearLabel(p60.taxYear).replace('/', '-')} ${p60.employer} P60 (${if (edited) "edited" else "typed"}).pdf",
        texts = UkP60Strategies.manualP60Lines(p60),
    )

/** What editing an imported P60 needs, besides importing the edited one. */
class P60Editor(
    transferSourceRepository: TransferSourceReadRepository,
    csvImportRepository: CsvImportReadRepository,
    accountRepository: AccountReadRepository,
    tradeRepository: TradeReadRepository,
    maintenance: Maintenance,
    importEngine: ImportEngine,
) {
    private val editor =
        TypedImportEditor(transferSourceRepository, csvImportRepository, accountRepository, tradeRepository, maintenance, importEngine)

    /** The file [original] was imported from. */
    suspend fun fileOf(original: TaxYearP60): CsvImport = editor.fileOf("P60", original.p60.firstOrNull()?.transferId)

    /** The transfers [original] booked: all the file may hold for it to be edited in place. */
    fun ownTransfers(original: TaxYearP60): Set<TransferId> = original.p60.mapTo(mutableSetOf()) { it.transferId }

    /**
     * Replaces [original] with [edited]: unimports the file [original] came from, then [importTyped] books [edited] as
     * a typed P60. The file is left ignored, so it can be restored; if the edit isn't imported, the file is imported
     * again as it was. Refused when the file holds more than [original]'s figures.
     */
    suspend fun replace(
        original: TaxYearP60,
        edited: ManualP60,
        importTyped: suspend (ManualP60, Boolean) -> Unit,
        reimport: suspend (CsvImport) -> Unit,
    ) {
        editor.replace(
            what = "P60",
            anchor = original.p60.firstOrNull()?.transferId,
            own = original.p60.mapTo(mutableSetOf()) { it.transferId },
            importTyped = { importTyped(edited, true) },
            reimport = reimport,
        )
    }
}

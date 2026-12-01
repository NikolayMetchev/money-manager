package com.moneymanager.ui.screens.payslips

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.builtin.UkPayslipStrategies
import com.moneymanager.builtin.UkPayslipStrategies.ManualItem
import com.moneymanager.builtin.UkPayslipStrategies.ManualPayslip
import com.moneymanager.csvimporter.PdfRowAssembler
import com.moneymanager.csvimporter.executeCsvUnimport
import com.moneymanager.csvimporter.planCsvUnimport
import com.moneymanager.domain.Maintenance
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.PayslipLine
import com.moneymanager.domain.model.PayslipTransfer
import com.moneymanager.domain.model.Source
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
import com.moneymanager.importengineapi.deleteCsvImport
import com.moneymanager.reconciliation.MissingPayslip
import com.moneymanager.reconciliation.PayPeriod
import com.moneymanager.reconciliation.Payslip
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlin.time.Clock

/** An employment's employer and employee number, from the `payslip` attribute's `<employer> #<number>`. */
internal fun splitEmployment(employment: String): Pair<String, String> {
    val at = employment.lastIndexOf(" #")
    return if (at < 0) employment to "" else employment.substring(0, at) to employment.substring(at + 2)
}

/**
 * The payslip a person starts from when filling in [missing]: the one before it, at the missing period's expected
 * pay day. Each line keeps its label and its amount, signed as the payslip printed it (an earning or a deduction going
 * back the other way is negative).
 */
internal fun draftFrom(missing: MissingPayslip): ManualPayslip = draftFrom(missing.basis, missing.expectedDate, missing.period)

/** [payslip] itself, as the form edits it. Null when it says no tax period. */
internal fun draftOf(payslip: Payslip): ManualPayslip? = payslip.period?.let { draftFrom(payslip, payslip.payDate, it) }

// [basis]'s lines, on [payDate] in [period].
private fun draftFrom(
    basis: Payslip,
    payDate: LocalDate,
    period: PayPeriod,
): ManualPayslip {
    val (employer, employeeNumber) = splitEmployment(basis.employment)
    val payroll = basis.lines.firstOrNull { it.line == PayslipLine.GROSS }?.targetAccountId
    return ManualPayslip(
        employer = employer,
        employeeNumber = employeeNumber,
        payDate = payDate,
        periodKind = period.kind.label,
        periodNumber = period.number,
        earnings = basis.earnings.map { ManualItem(it.description, it.signed(payroll, intoPayroll = true)) },
        deductions = basis.deductions.map { ManualItem(it.description, it.signed(payroll, intoPayroll = false)) },
    )
}

// An earning is positive when it goes into the payroll, a deduction when it leaves it.
private fun PayslipTransfer.signed(
    payroll: AccountId?,
    intoPayroll: Boolean,
): BigDecimal {
    val amount = amount.toDisplayValue()
    return if (intoPayroll == (targetAccountId == payroll)) amount else -amount
}

/**
 * Stages [payslip] as a PDF import of the lines UK Payslips reads (no PDF bytes: a person typed it), so applying it
 * books it like any payslip. Returns the staged import.
 */
suspend fun stageManualPayslip(
    importEngine: ImportEngine,
    payslip: ManualPayslip,
    edited: Boolean = false,
): CsvImportId {
    val lines = UkPayslipStrategies.manualPayslipLines(payslip).mapIndexed { index, text -> PdfTextLine(1, index + 1, text) }
    val staged = PdfRowAssembler.rawLines(lines)
    return importEngine.createPdfImport(
        fileName = "${payslip.payDate} ${payslip.employer} (${if (edited) "edited" else "filled in"}).pdf",
        headers = staged.headers,
        rows = staged.rows,
        fileChecksum = TYPED_CHECKSUM_PREFIX + lines.joinToString("\n") { it.text }.hashCode().toString(),
        fileLastModified = Clock.System.now(),
        pdf = PdfImportSource(ByteArray(0), lines),
    )
}

private fun refuse(message: String): Nothing = throw PayslipEditException(message)

// A typed payslip's checksum: what tells it from a PDF's.
private const val TYPED_CHECKSUM_PREFIX = "filled-in:"

/** Why a payslip can't be edited, said to the person editing it. */
class PayslipEditException(
    message: String,
) : Exception(message)

/** What editing an imported payslip needs, besides importing the edited one. */
class PayslipEditor(
    private val transferSourceRepository: TransferSourceReadRepository,
    private val csvImportRepository: CsvImportReadRepository,
    private val accountRepository: AccountReadRepository,
    private val tradeRepository: TradeReadRepository,
    private val maintenance: Maintenance,
    private val importEngine: ImportEngine,
) {
    /**
     * Replaces [original] with [edited]: unimports the file [original] came from, then [importTyped] books [edited] as
     * a typed payslip, so it matches and breaks down as any payslip does. The file is left ignored, so a PDF can be
     * restored by un-ignoring and importing it; a typed one is deleted once its replacement is in. If the edited payslip
     * isn't imported, the file is imported again as it was. Refused when the file holds more than [original].
     */
    suspend fun replace(
        original: Payslip,
        edited: ManualPayslip,
        importTyped: suspend (ManualPayslip, Boolean) -> Unit,
        reimport: suspend (CsvImport) -> Unit,
    ) {
        val gross =
            original.lines.firstOrNull { it.line == PayslipLine.GROSS }
                ?: refuse("This payslip has no gross pay, so its file can't be found")
        val importId =
            transferSourceRepository
                .getSourcesForTransaction(gross.transferId)
                .sortedBy { it.revisionId }
                .map { it.source }
                .filterIsInstance<Source.File>()
                .firstOrNull()
                ?.importId ?: refuse("This payslip wasn't imported from a file")
        val file = csvImportRepository.getImport(importId).first() ?: refuse("This payslip's file is gone")
        val plan = planCsvUnimport(importId, csvImportRepository)
        val own = original.lines.mapTo(mutableSetOf()) { it.transferId }
        if (!own.containsAll(plan.transferIds)) {
            refuse("${file.originalFileName} holds more than this payslip, so it can't be edited here")
        }
        executeCsvUnimport(plan, accountRepository, tradeRepository, maintenance, importEngine)
        var replaced = false
        try {
            importTyped(edited, true)
            replaced = true
        } finally {
            if (!replaced) {
                withContext(NonCancellable) {
                    importEngine.import(ImportBatch(csvImportMutations = listOf(CsvImportMutation.SetIgnored(importId, ignored = false))))
                    reimport(checkNotNull(csvImportRepository.getImport(importId).first()))
                }
            }
        }
        if (file.fileChecksum.startsWith(TYPED_CHECKSUM_PREFIX)) importEngine.deleteCsvImport(importId)
    }
}

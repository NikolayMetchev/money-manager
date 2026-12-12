package com.moneymanager.ui.screens.payslips

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.builtin.UkPayslipStrategies
import com.moneymanager.builtin.UkPayslipStrategies.ManualItem
import com.moneymanager.builtin.UkPayslipStrategies.ManualPayslip
import com.moneymanager.domain.Maintenance
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.PayslipLine
import com.moneymanager.domain.model.PayslipTransfer
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.csv.CsvImport
import com.moneymanager.domain.repository.AccountReadRepository
import com.moneymanager.domain.repository.CsvImportReadRepository
import com.moneymanager.domain.repository.TradeReadRepository
import com.moneymanager.domain.repository.TransferSourceReadRepository
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.reconciliation.EmploymentPayslips
import com.moneymanager.reconciliation.MissingPayslip
import com.moneymanager.reconciliation.PayPeriod
import com.moneymanager.reconciliation.Payslip
import com.moneymanager.reconciliation.expectedRunningTotals
import com.moneymanager.reconciliation.runningTotalLabel
import kotlinx.datetime.LocalDate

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
internal fun draftFrom(
    missing: MissingPayslip,
    plan: EmploymentPayslips? = null,
): ManualPayslip =
    draftFrom(missing.basis, missing.expectedDate, missing.period, keepTotals = false).copy(
        // What it should print to date, for a person to confirm against the paper.
        accumulations =
            plan?.expectedRunningTotals(missing).orEmpty().map { [label, amount] ->
                ManualItem(label, amount.toDisplayValue())
            },
    )

/**
 * [payslip] itself, as the form edits it, under [period]: only what was read from it, so a running total the form lacks
 * is one the payslip lacks.
 */
internal fun draftOf(
    payslip: Payslip,
    period: PayPeriod,
): ManualPayslip = draftFrom(payslip, payslip.payDate, period, keepTotals = true)

// [basis]'s lines, on [payDate] in [period].
private fun draftFrom(
    basis: Payslip,
    payDate: LocalDate,
    period: PayPeriod,
    // The taxable pay and its running total belong to the payslip itself, so a fill-in starts without them.
    keepTotals: Boolean,
): ManualPayslip {
    val [employer, employeeNumber] = splitEmployment(basis.employment)
    val payroll = basis.payroll
    return ManualPayslip(
        employer = employer,
        employeeNumber = employeeNumber,
        payDate = payDate,
        periodKind = period.kind.label,
        periodNumber = period.number,
        // Expenses are one payslip's own, so a fill-in starts without them. Their label marks them again on import.
        earnings =
            (basis.earnings + basis.reimbursements.filter { keepTotals })
                .map { ManualItem(it.description, it.signed(payroll, intoPayroll = true)) },
        deductions = basis.deductions.map { ManualItem(it.description, it.signed(payroll, intoPayroll = false)) },
        employerContributions = basis.employerContributions.map { ManualItem(it.description, it.amount.toDisplayValue()) },
        grossTaxable =
            basis.grossTaxable
                ?.takeIf { keepTotals }
                ?.amount
                ?.toDisplayValue(),
        accumulations =
            basis.accumulations
                .filter { keepTotals }
                .map { ManualItem(it.runningTotalLabel, it.amount.toDisplayValue()) },
    )
}

// An earning is positive when it goes into the payroll, a deduction when it leaves it. With no payroll known, as printed.
private fun PayslipTransfer.signed(
    payroll: AccountId?,
    intoPayroll: Boolean,
): BigDecimal {
    val amount = amount.toDisplayValue()
    return if (payroll == null || intoPayroll == (targetAccountId == payroll)) amount else -amount
}

/**
 * Stages [payslip] as a PDF import of the lines UK Payslips reads (no PDF bytes: a person typed it), so applying it
 * books it like any payslip. Returns the staged import.
 */
suspend fun stageManualPayslip(
    importEngine: ImportEngine,
    payslip: ManualPayslip,
    edited: Boolean = false,
): CsvImportId =
    stageTypedPdf(
        importEngine,
        fileName = "${payslip.payDate} ${payslip.employer} (${if (edited) "edited" else "filled in"}).pdf",
        texts = UkPayslipStrategies.manualPayslipLines(payslip),
    )

/** What editing an imported payslip needs, besides importing the edited one. */
class PayslipEditor(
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
    suspend fun fileOf(original: Payslip): CsvImport = editor.fileOf("payslip", anchorOf(original))

    // The gross line when there is one; a badly scanned payslip may have none, and any line but the net pay names its file
    // (the net pay is also the bank record, which a bank import names).
    private fun anchorOf(original: Payslip): TransferId? =
        (original.lines.firstOrNull { it.line == PayslipLine.GROSS } ?: original.lines.firstOrNull { it.line != PayslipLine.NET })
            ?.transferId

    /** The transfers [original] booked: all the file may hold for it to be edited in place. */
    fun ownTransfers(original: Payslip): Set<TransferId> = original.lines.mapTo(mutableSetOf()) { it.transferId }

    /**
     * Replaces [original] with [edited]: unimports the file [original] came from, then [importTyped] books [edited] as
     * a typed payslip, so it matches and breaks down as any payslip does. The file, PDF or typed, is left ignored, so it
     * can be restored by un-ignoring and importing it (an imported file can't be deleted: its records' history names
     * it). If the edited payslip isn't imported, the file is imported again as it was. Refused when the file holds more
     * than [original].
     */
    suspend fun replace(
        original: Payslip,
        edited: ManualPayslip,
        importTyped: suspend (ManualPayslip, Boolean) -> Unit,
        reimport: suspend (CsvImport) -> Unit,
    ) {
        editor.replace(
            what = "payslip",
            anchor = anchorOf(original),
            own = original.lines.mapTo(mutableSetOf()) { it.transferId },
            importTyped = { importTyped(edited, true) },
            reimport = reimport,
        )
    }
}

/** [this] with the running total [label] as [amount], in place of any it has under that label. */
internal fun ManualPayslip.withRunningTotal(
    label: String,
    amount: BigDecimal,
): ManualPayslip = copy(accumulations = accumulations.filterNot { it.label.equals(label, ignoreCase = true) } + ManualItem(label, amount))

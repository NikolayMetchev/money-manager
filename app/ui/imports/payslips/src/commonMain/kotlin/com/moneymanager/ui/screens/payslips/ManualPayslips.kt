package com.moneymanager.ui.screens.payslips

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.builtin.UkPayslipStrategies
import com.moneymanager.builtin.UkPayslipStrategies.ManualItem
import com.moneymanager.builtin.UkPayslipStrategies.ManualPayslip
import com.moneymanager.csvimporter.PdfRowAssembler
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.PayslipLine
import com.moneymanager.domain.model.PayslipTransfer
import com.moneymanager.domain.model.csv.PdfImportSource
import com.moneymanager.domain.model.csv.PdfTextLine
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.importengineapi.createPdfImport
import com.moneymanager.reconciliation.MissingPayslip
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
internal fun draftFrom(missing: MissingPayslip): ManualPayslip {
    val previous = missing.previous
    val (employer, employeeNumber) = splitEmployment(previous.employment)
    val payroll = previous.lines.firstOrNull { it.line == PayslipLine.GROSS }?.targetAccountId
    return ManualPayslip(
        employer = employer,
        employeeNumber = employeeNumber,
        payDate = missing.expectedDate,
        periodKind = missing.period.kind.label,
        periodNumber = missing.period.number,
        earnings = previous.earnings.map { ManualItem(it.description, it.signed(payroll, intoPayroll = true)) },
        deductions = previous.deductions.map { ManualItem(it.description, it.signed(payroll, intoPayroll = false)) },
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
): CsvImportId {
    val lines = UkPayslipStrategies.manualPayslipLines(payslip).mapIndexed { index, text -> PdfTextLine(1, index + 1, text) }
    val staged = PdfRowAssembler.rawLines(lines)
    return importEngine.createPdfImport(
        fileName = "${payslip.payDate} ${payslip.employer} (filled in).pdf",
        headers = staged.headers,
        rows = staged.rows,
        fileChecksum = "filled-in:" + lines.joinToString("\n") { it.text }.hashCode().toString(),
        fileLastModified = Clock.System.now(),
        pdf = PdfImportSource(ByteArray(0), lines),
    )
}

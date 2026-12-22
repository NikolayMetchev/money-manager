package com.moneymanager.ui.screens.payslips

import com.moneymanager.domain.model.Transfer
import com.moneymanager.localsettings.UiStateStore
import com.moneymanager.reconciliation.EmploymentPayslips
import com.moneymanager.reconciliation.MissingPayslip
import com.moneymanager.reconciliation.Payslip
import com.moneymanager.reconciliation.fillInOn
import com.moneymanager.reconciliation.isPaidOn
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.builtins.serializer

/** Where the Payslips tab remembers its selection. */
internal const val PAYSLIP_SELECTION_KEY = "imports.payslips.selected"

/** What the payslip list is showing, by the key it is selected and remembered by, and the day it falls on. */
internal sealed interface PayslipEntry {
    val key: String
    val date: LocalDate

    data class Imported(
        val payslip: Payslip,
    ) : PayslipEntry {
        override val key = "${payslip.employment}|${payslip.payDate}|${payslip.period}"
        override val date get() = payslip.payDate
    }

    data class Missing(
        val missing: MissingPayslip,
    ) : PayslipEntry {
        override val key = "${missing.employment}|missing|${missing.period.taxYear}|${missing.period}"
        override val date get() = missing.expectedDate
    }

    data class SalaryPayment(
        val employment: String,
        val transfer: Transfer,
        val fillIn: MissingPayslip?,
    ) : PayslipEntry {
        override val key = "$employment|payment|${transfer.id.id}"
        override val date get() = transfer.timestamp.toLocalDateTime(PAY_DAY_ZONE).date
    }
}

internal fun EmploymentPayslips.entries(): List<PayslipEntry> =
    payslips.map { PayslipEntry.Imported(it) } +
        missing.map { PayslipEntry.Missing(it) } +
        unmatchedSalaryPayments.map { salaryPaymentEntry(it) }

// A skipped period the bank paid, or that a payslip with no period stands for, is listed as that and not as missing.
internal fun EmploymentPayslips.entryFor(gap: MissingPayslip): PayslipEntry {
    val entries = entries()
    return entries.firstOrNull { it is PayslipEntry.Missing && it.missing == gap }
        ?: entries.firstOrNull {
            val standsFor = it is PayslipEntry.SalaryPayment || (it is PayslipEntry.Imported && it.payslip.period == null)
            standsFor && gap.isPaidOn(it.date)
        }
        ?: PayslipEntry.Missing(gap)
}

// A salary payment is filled in as the payslip of its own pay day.
private fun EmploymentPayslips.salaryPaymentEntry(transfer: Transfer) =
    PayslipEntry.SalaryPayment(employment, transfer, fillInOn(transfer.timestamp.toLocalDateTime(PAY_DAY_ZONE).date))

internal val PAY_DAY_ZONE = TimeZoneContext.System.get("Europe/London")

/** Makes [payslip] the one the Payslips tab shows when it next opens, as clicking it in the list would. */
fun selectPayslip(
    store: UiStateStore?,
    payslip: Payslip,
) {
    store?.put(PAYSLIP_SELECTION_KEY, String.serializer(), PayslipEntry.Imported(payslip).key)
}

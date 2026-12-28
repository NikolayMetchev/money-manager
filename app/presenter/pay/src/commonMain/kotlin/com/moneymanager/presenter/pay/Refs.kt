package com.moneymanager.presenter.pay

import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.WholeWidth
import kotlinx.datetime.LocalDate

/** The page of a payslip. */
data class PayslipRef(
    val transaction: Long,
) : PageRef

/** The page of a payslip that is missing. */
data class MissingPayRef(
    val subject: String,
    val payDay: LocalDate,
) : PageRef

/** The page of a payment that no payslip explains. */
data class PaidWithoutRef(
    val subject: String,
    val transaction: Long,
) : PageRef

/** A year of a job, with its document. */
data class PayYearRef(
    val subject: String,
    val start: LocalDate,
) : PageRef

data class PensionRef(
    val account: Long,
) : PageRef

/** The form for a payslip that isn't here, paid on [date]. */
data class FillPayslipRef(
    val subject: String,
    val date: LocalDate,
) : PageRef

/** The form for the document of a year. */
data class FillYearRef(
    val subject: String,
    val start: LocalDate,
) : PageRef

/** The form that corrects what was misread of a payslip's file. */
data class CorrectPayslipRef(
    val transaction: Long,
) : WholeWidth

/** The form that corrects what was misread of the document of a year. */
data class CorrectYearRef(
    val subject: String,
    val start: LocalDate,
) : WholeWidth

/** The form for a payslip of a job that has none yet. */
data object NewPayslipRef : PageRef

package com.moneymanager.screens.pay

import com.moneymanager.pages.frame.PageRef
import com.moneymanager.pages.frame.Place
import com.moneymanager.pages.pay.CorrectPayslipRef
import com.moneymanager.pages.pay.FillPayslipRef
import com.moneymanager.pages.pay.FillYearRef
import com.moneymanager.pages.pay.MissingPayRef
import com.moneymanager.pages.pay.PaidWithoutRef
import com.moneymanager.pages.pay.PayPages
import com.moneymanager.pages.pay.PayYearRef
import com.moneymanager.pages.pay.PayslipRef
import com.moneymanager.pages.pay.PensionRef
import com.moneymanager.screens.frame.PaneContent
import com.moneymanager.screens.frame.Screens

/** The Pay place: the list of pay, the page of a payslip, a year and a pension, and the forms. */
class PayScreens(
    private val pages: PayPages,
) : Screens {
    override fun list(place: Place): PaneContent? = if (place == Place.PAY) ({ PayListPane(pages) }) else null

    override fun page(ref: PageRef): PaneContent? =
        when (ref) {
            is PayslipRef -> ({ PayslipPane(pages, ref) })
            is MissingPayRef -> ({ MissingPane(ref, { pages.missing(ref.subject, ref.payDay) }, pages) })
            is PaidWithoutRef -> ({ MissingPane(ref, { pages.paidWithout(ref.subject, ref.transaction) }, pages) })
            is PayYearRef -> ({ YearPane(pages, ref) })
            is PensionRef -> ({ PensionPane(pages, ref) })
            is FillPayslipRef -> ({ FormPane(pages, ref) { pages.fillPayslip(ref.subject, ref.date) } })
            is FillYearRef -> ({ FormPane(pages, ref) { pages.fillYear(ref.subject, ref.start) } })
            is CorrectPayslipRef -> ({ FormPane(pages, ref) { pages.correct(ref.transaction) } })
            else -> null
        }
}

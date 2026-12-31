package com.moneymanager.ui.screens.payslips

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.core.TypePayRef
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.pay.CorrectPayslipRef
import com.moneymanager.presenter.pay.CorrectYearRef
import com.moneymanager.presenter.pay.FillPayslipRef
import com.moneymanager.presenter.pay.FillYearRef
import com.moneymanager.presenter.pay.MissingPayRef
import com.moneymanager.presenter.pay.NewPayslipRef
import com.moneymanager.presenter.pay.PaidWithoutRef
import com.moneymanager.presenter.pay.PayPages
import com.moneymanager.presenter.pay.PayYearRef
import com.moneymanager.presenter.pay.PayslipRef
import com.moneymanager.presenter.pay.PensionRef
import com.moneymanager.presenter.why.WhyPages
import com.moneymanager.ui.foundation.PageRead
import com.moneymanager.ui.foundation.PaneContent
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.Screens
import com.moneymanager.ui.screens.accounts.AccountExtras
import com.moneymanager.ui.screens.why.PageExtras
import com.moneymanager.ui.screens.why.TransactionExtras

/** The Pay place: the list of pay, the page of a payslip, a year and a pension, and the forms. */
class PayScreens(
    private val pages: PayPages,
    private val why: WhyPages,
) : Screens,
    AccountExtras {
    override fun list(place: Place): PaneContent? = if (place == Place.PAY) ({ PayListPane(pages) }) else null

    override fun page(ref: PageRef): PaneContent? =
        when (ref) {
            is PayslipRef -> ({ PayslipPane(pages, why, ref) })
            is MissingPayRef -> ({ MissingPane(ref, { pages.missing(ref.subject, ref.payDay) }, pages) })
            is PaidWithoutRef -> ({ MissingPane(ref, { pages.paidWithout(ref.subject, ref.transaction) }, pages) })
            is PayYearRef -> ({ YearPane(pages, ref) })
            is PensionRef -> ({ PensionPane(pages, ref) })
            is FillPayslipRef -> ({ FormPane(pages, why, ref) { listOf(pages.fillPayslip(ref.subject, ref.date)) } })
            NewPayslipRef -> ({ FormPane(pages, why, ref) { listOf(pages.blankPayslip()) } })
            is FillYearRef -> ({ FormPane(pages, why, ref) { listOfNotNull(pages.fillYear(ref.subject, ref.start)) } })
            is CorrectPayslipRef -> ({ FormPane(pages, why, ref) { pages.correct(ref.transaction) } })
            is CorrectYearRef -> ({ FormPane(pages, why, ref) { pages.correctYear(ref.subject, ref.start) } })
            is TypePayRef -> ({ TypeFilePane(pages, why, ref) })
            else -> null
        }

    @Composable
    override fun PaneScope.actionsOf(account: Long): List<PageAction> {
        val result by readCached("imports.payslips.pageOfAccount", pages, account) { pages.pageOfAccount(account) }
        val found = (result as? PageRead.Ready)?.value ?: return emptyList()
        return listOf(PageAction("Open in Pay") { open(found) })
    }

    /** [other] with the way to Pay added to the page of a transaction that is a payslip, or a document of a year. */
    fun extras(other: TransactionExtras): TransactionExtras =
        object : TransactionExtras {
            @Composable
            override fun PaneScope.extrasOf(transaction: Long): PageExtras {
                val extras = other.run { extrasOf(transaction) }
                val result by readCached("imports.payslips.pageOf", pages, transaction) { pages.pageOf(transaction) }
                val found = (result as? PageRead.Ready)?.value ?: return extras
                val says = if (found is PayslipRef) "This is a payslip" else "This is in Pay"
                return PageExtras(extras.actions + PageAction(says) { open(found) }, extras.details)
            }
        }
}

package com.moneymanager.tui

import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.pay.PayItem
import com.moneymanager.presenter.pay.PayslipRef
import com.moneymanager.presenter.spending.GroupOrder
import com.moneymanager.presenter.spending.UncategorisedRef
import kotlin.test.Test
import kotlin.test.assertNotNull

private suspend fun Driver.years() =
    pages.pay
        .list(emptySet())
        .jobs
        .flatMap { it.years }

private suspend fun Driver.items(): List<PayItem> = years().flatMap { it.toCheck + it.agreeing }

private suspend fun Driver.uncategorised(): Int =
    pages.spending
        .uncategorised(null, emptySet())
        .model(true, GroupOrder.entries.first())
        .count

class PaySpendingSavingTest {
    @Test
    fun aMissingPayslipIsFilledInAndCorrected() =
        driven {
            val missing = assertNotNull(items().firstOrNull { it.problem == "Missing" })
            session.goTo(Place.PAY)
            session.open(missing.ref)
            settle()
            see("[Fill it in]")
            enter("[Fill it in]")
            see("Pay day")
            enter("[Preview and save]")
            saved("the payslip") { items().none { it.problem == "Missing" } }
            // The form closes when the save is done.
            until("the form to close") { "Preview and save" !in text() && "Pay day:" !in text() }

            val slip = assertNotNull(items().first { it.ref is PayslipRef && it.name == "month 5" }.ref as? PayslipRef)
            session.goTo(Place.PAY)
            session.open(slip)
            settle()
            see("Net")
            enter("[Correct]")
            see("Pay day")
            enter("Tax code:")
            answer("1100L", to = "Tax code")
            enter("[Preview and save]")
            saved("the new tax code") {
                pages.pay
                    .payslip(slip.transaction)
                    ?.facts
                    .orEmpty()
                    .any { "1100L" in it }
            }
        }

    @Test
    fun aMonthWithNoPayslipIsSaidToHaveNone() =
        driven {
            val missing = assertNotNull(items().firstOrNull { it.problem == "Missing" })
            session.goTo(Place.PAY)
            session.open(missing.ref)
            settle()
            see("[Fill it in]")
            enter("[There was none]")
            saved("it to be said") { items().none { it.problem == "Missing" } }
        }

    @Test
    fun aGroupUnfoldsToItsPaymentsAndOneCanBeLeftOut() =
        driven {
            session.goTo(Place.SPENDING)
            session.open(UncategorisedRef(allTime = true))
            settle()
            see("No category")
            enter("▸")
            see("Open it")
            // Indented as a payment is: the boxes above the groups are ticked too.
            enter("    [x]")
            see("    [ ]")
            enter("    [ ]")
            until("the payment to be ticked again") { "    [ ]" !in text() }
            enter("▾")
            until("the group to fold") { "Open it" !in text() }
        }

    @Test
    fun paymentsWithoutACategoryAreGivenOneAndItIsUndone() =
        driven {
            val before = uncategorised()
            check(before > 0) { "Everything has a category" }
            session.goTo(Place.SPENDING)
            session.open(UncategorisedRef(allTime = true))
            settle()
            see("No category")
            enter("[Give a category …]")
            pick("A new category", title = "Category of")
            answer("Odds and ends", to = "Name of the category")
            saved("the category") { uncategorised() < before }
            enter("[Undo what was just saved]")
            saved("it to be undone") { uncategorised() == before }
        }
}
